package com.parosurvivors.gateway.waf;

import com.parosurvivors.gateway.edge.ClientIpResolver;
import com.parosurvivors.gateway.error.GatewayErrorCode;
import com.parosurvivors.gateway.error.GatewayErrorWriter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * WAF (Web Application Firewall) integrado en el API gateway. Es el PRIMER control tras el correlation id
 * (orden {@code HIGHEST_PRECEDENCE + 10}): una petición maliciosa se corta antes de gastar validación JWT, Redis
 * del rate limit o un viaje al backend. Pasos:
 * <ol>
 *   <li><b>IP baneada</b> (reincidente) → 403 {@code WAF_BLOCKED} + {@code Retry-After}.</li>
 *   <li><b>Cabecera de la petición</b>: método permitido, escáneres por User-Agent, firmas en ruta/query/headers.</li>
 *   <li><b>Cuerpo</b> (JSON / form / text; nunca multipart): límite de tamaño (413) y firmas. El cuerpo se lee
 *       una vez, se inspecciona y se re-sirve intacto al proxy.</li>
 *   <li>En modo {@code BLOCK} cada bloqueo suma un strike; {@code strikes} en {@code window} ⇒ baneo temporal.</li>
 * </ol>
 * Modo {@code DETECT}: registra y mide, pero deja pasar (para afinar falsos positivos antes de bloquear).
 * Métrica {@code gateway.waf.match{rule,category,target,action}}.
 */
public class WafWebFilter implements WebFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(WafWebFilter.class);
    public static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 10;
    static final String METRIC = "gateway.waf.match";
    private static final String BLOCK_MESSAGE = "La petición fue bloqueada por la política de seguridad.";

    private final WafProperties properties;
    private final WafInspector inspector;
    private final WafBanStore banStore;
    private final ClientIpResolver ipResolver;
    private final GatewayErrorWriter errorWriter;
    private final MeterRegistry meters;

    public WafWebFilter(WafProperties properties, WafInspector inspector, WafBanStore banStore,
                        ClientIpResolver ipResolver, GatewayErrorWriter errorWriter, MeterRegistry meters) {
        this.properties = properties;
        this.inspector = inspector;
        this.banStore = banStore;
        this.ipResolver = ipResolver;
        this.errorWriter = errorWriter;
        this.meters = meters;
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String path = request.getPath().value();
        if (!properties.isEnabled() || isExcluded(path)) {
            return chain.filter(exchange);
        }
        String ip = ipResolver.resolve(exchange);
        boolean blocking = properties.getMode() == WafProperties.Mode.BLOCK;

        Mono<Long> banCheck = blocking ? banStore.banSecondsRemaining(ip) : Mono.just(0L);
        return banCheck.flatMap(banSeconds -> {
            if (banSeconds > 0) {
                meters.counter(METRIC, "rule", "ban", "category", "BANNED_IP", "target", "IP", "action", "block")
                        .increment();
                exchange.getResponse().getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(banSeconds));
                return errorWriter.write(exchange, HttpStatus.FORBIDDEN, GatewayErrorCode.WAF_BLOCKED,
                        BLOCK_MESSAGE, null);
            }
            String method = request.getMethod() == null ? null : request.getMethod().name();
            Optional<WafMatch> match = inspector.inspect(method, request.getURI().getRawPath(),
                    request.getURI().getRawQuery(), request.getHeaders());
            if (match.isPresent() && blocking) {
                return block(exchange, ip, match.get());
            }
            match.ifPresent(m -> detected(exchange, ip, m));
            return inspectBodyThenContinue(exchange, chain, ip, blocking);
        });
    }

    private Mono<Void> inspectBodyThenContinue(ServerWebExchange exchange, WebFilterChain chain, String ip,
                                               boolean blocking) {
        ServerHttpRequest request = exchange.getRequest();
        MediaType contentType = request.getHeaders().getContentType();
        if (!properties.isInspectBody() || !mayHaveBody(request.getMethod())
                || !WafInspector.isInspectable(contentType)) {
            return chain.filter(exchange);
        }
        long maxBytes = properties.getMaxBodySize().toBytes();
        long contentLength = request.getHeaders().getContentLength();
        if (contentLength == 0) {
            return chain.filter(exchange);
        }
        if (contentLength > maxBytes) {
            return tooLarge(exchange);
        }
        return DataBufferUtils.join(request.getBody(), (int) Math.min(Integer.MAX_VALUE, maxBytes))
                .map(buffer -> {
                    byte[] bytes = new byte[buffer.readableByteCount()];
                    buffer.read(bytes);
                    DataBufferUtils.release(buffer);
                    return bytes;
                })
                .defaultIfEmpty(new byte[0])
                .map(Optional::of)
                .onErrorResume(DataBufferLimitException.class, ex -> Mono.just(Optional.empty()))
                .flatMap(maybeBytes -> {
                    if (maybeBytes.isEmpty()) {
                        return tooLarge(exchange);
                    }
                    byte[] bytes = maybeBytes.get();
                    Optional<WafMatch> match = inspector.inspectBody(contentType, bytes);
                    if (match.isPresent() && blocking) {
                        return block(exchange, ip, match.get());
                    }
                    match.ifPresent(m -> detected(exchange, ip, m));
                    return chain.filter(exchange.mutate().request(replayBody(exchange, bytes)).build());
                });
    }

    /** Re-sirve el cuerpo ya leído (idéntico, misma longitud) al resto de la cadena y al proxy. */
    private static ServerHttpRequest replayBody(ServerWebExchange exchange, byte[] bytes) {
        return new ServerHttpRequestDecorator(exchange.getRequest()) {
            @Override
            public Flux<DataBuffer> getBody() {
                if (bytes.length == 0) {
                    return Flux.empty();
                }
                return Flux.defer(() -> Flux.just(exchange.getResponse().bufferFactory().wrap(bytes)));
            }
        };
    }

    private Mono<Void> block(ServerWebExchange exchange, String ip, WafMatch match) {
        meters.counter(METRIC, "rule", match.ruleId(), "category", match.category().name(),
                "target", match.target().name(), "action", "block").increment();
        log.warn("WAF BLOCK rule={} category={} target={} ip={} {} {} sample=\"{}\" requestId={}",
                match.ruleId(), match.category(), match.target(), ip, exchange.getRequest().getMethod(),
                exchange.getRequest().getPath().value(), match.sample(), requestId(exchange));
        return banStore.recordStrike(ip)
                .then(errorWriter.write(exchange, HttpStatus.FORBIDDEN, GatewayErrorCode.WAF_BLOCKED,
                        BLOCK_MESSAGE, null));
    }

    private void detected(ServerWebExchange exchange, String ip, WafMatch match) {
        meters.counter(METRIC, "rule", match.ruleId(), "category", match.category().name(),
                "target", match.target().name(), "action", "detect").increment();
        log.warn("WAF DETECT (no bloquea) rule={} category={} target={} ip={} {} {} sample=\"{}\" requestId={}",
                match.ruleId(), match.category(), match.target(), ip, exchange.getRequest().getMethod(),
                exchange.getRequest().getPath().value(), match.sample(), requestId(exchange));
    }

    private Mono<Void> tooLarge(ServerWebExchange exchange) {
        meters.counter(METRIC, "rule", "920300", "category", "PROTOCOL", "target", "BODY", "action", "block")
                .increment();
        return errorWriter.write(exchange, HttpStatus.PAYLOAD_TOO_LARGE, GatewayErrorCode.PAYLOAD_TOO_LARGE,
                "El cuerpo de la petición supera el tamaño permitido.", null);
    }

    private boolean isExcluded(String path) {
        for (String prefix : properties.getExcludedPaths()) {
            if (path.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static boolean mayHaveBody(HttpMethod method) {
        return HttpMethod.POST.equals(method) || HttpMethod.PUT.equals(method) || HttpMethod.PATCH.equals(method)
                || HttpMethod.DELETE.equals(method);
    }

    private static String requestId(ServerWebExchange exchange) {
        return exchange.getRequest().getHeaders().getFirst(GatewayErrorWriter.CORRELATION_ID_HEADER);
    }
}
