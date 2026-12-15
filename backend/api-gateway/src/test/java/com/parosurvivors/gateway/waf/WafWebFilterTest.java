package com.parosurvivors.gateway.waf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.parosurvivors.gateway.edge.ClientIpResolver;
import com.parosurvivors.gateway.error.GatewayErrorWriter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.util.unit.DataSize;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/** WAF en la cadena del gateway: bloquea, banea, re-sirve el cuerpo intacto, limita tamaño y modo DETECT. */
@ExtendWith(MockitoExtension.class)
class WafWebFilterTest {

    private static final String CLIENT_IP = "203.0.113.50";
    private static final InetSocketAddress ADDRESS = new InetSocketAddress(CLIENT_IP, 40000);

    @Mock private WafBanStore banStore;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private WafProperties properties;

    @BeforeEach
    void setUp() {
        properties = new WafProperties();
        lenient().when(banStore.banSecondsRemaining(anyString())).thenReturn(Mono.just(0L));
        lenient().when(banStore.recordStrike(anyString())).thenReturn(Mono.just(false));
    }

    private WafWebFilter filter() {
        return new WafWebFilter(properties, new WafInspector(properties, new ObjectMapper()), banStore,
                new ClientIpResolver(List.of("10.0.0.0/8")),
                new GatewayErrorWriter(new ObjectMapper(), meters), meters);
    }

    private static MockServerHttpRequest.BaseBuilder<?> from(MockServerHttpRequest.BaseBuilder<?> builder) {
        return builder.remoteAddress(ADDRESS);
    }

    private static WebFilterChain recording(AtomicBoolean chained) {
        return e -> {
            chained.set(true);
            return Mono.empty();
        };
    }

    @Test
    void cleanRequest_passes() {
        AtomicBoolean chained = new AtomicBoolean();
        MockServerWebExchange exchange = MockServerWebExchange.from(
                from(MockServerHttpRequest.get("/api/v1/services?q=plomero")));

        filter().filter(exchange, recording(chained)).block();

        assertThat(chained).isTrue();
        verify(banStore, never()).recordStrike(anyString());
    }

    @Test
    void attackInQuery_is403WafBlocked_andRecordsStrike() {
        AtomicBoolean chained = new AtomicBoolean();
        MockServerWebExchange exchange = MockServerWebExchange.from(
                from(MockServerHttpRequest.get("/api/v1/services?q=1%27%20UNION%20SELECT%201--")));

        filter().filter(exchange, recording(chained)).block();

        assertThat(chained).isFalse();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(exchange.getResponse().getBodyAsString().block()).contains("\"code\":\"WAF_BLOCKED\"");
        verify(banStore).recordStrike(CLIENT_IP);
        assertThat(meters.find(WafWebFilter.METRIC).tag("rule", "942100").tag("action", "block").counter())
                .isNotNull();
    }

    @Test
    void bannedIp_isBlockedEvenForCleanRequests_withRetryAfter() {
        when(banStore.banSecondsRemaining(CLIENT_IP)).thenReturn(Mono.just(600L));
        AtomicBoolean chained = new AtomicBoolean();
        MockServerWebExchange exchange = MockServerWebExchange.from(
                from(MockServerHttpRequest.get("/api/v1/services")));

        filter().filter(exchange, recording(chained)).block();

        assertThat(chained).isFalse();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(exchange.getResponse().getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("600");
    }

    @Test
    void cleanJsonBody_isReplayedIntactDownstream() {
        String json = "{\"title\":\"Pintura\",\"description\":\"Casas & apartamentos; precio < 100\"}";
        AtomicReference<String> downstreamBody = new AtomicReference<>();
        WebFilterChain chain = e -> DataBufferUtils.join(e.getRequest().getBody())
                .map(buffer -> buffer.toString(StandardCharsets.UTF_8))
                .doOnNext(downstreamBody::set)
                .then();
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.post("/api/v1/services").remoteAddress(ADDRESS).contentType(MediaType.APPLICATION_JSON).body(json));

        filter().filter(exchange, chain).block();

        assertThat(downstreamBody.get()).isEqualTo(json);
        assertThat(exchange.getResponse().getStatusCode()).isNull(); // no escrito por el WAF
    }

    @Test
    void attackInJsonBody_is403() {
        AtomicBoolean chained = new AtomicBoolean();
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.post("/api/v1/reports").remoteAddress(ADDRESS).contentType(MediaType.APPLICATION_JSON)
                .body("{\"reason\":\"<img src=x onerror=alert(document.cookie)>\"}"));

        filter().filter(exchange, recording(chained)).block();

        assertThat(chained).isFalse();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void oversizedInspectableBody_is413() {
        properties.setMaxBodySize(DataSize.ofBytes(16));
        AtomicBoolean chained = new AtomicBoolean();
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.post("/api/v1/services").remoteAddress(ADDRESS).contentType(MediaType.APPLICATION_JSON)
                .body("{\"description\":\"" + "a".repeat(100) + "\"}"));

        filter().filter(exchange, recording(chained)).block();

        assertThat(chained).isFalse();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
        assertThat(exchange.getResponse().getBodyAsString().block()).contains("PAYLOAD_TOO_LARGE");
    }

    @Test
    void multipartUpload_isNotInspectedNorSizeLimited() {
        properties.setMaxBodySize(DataSize.ofBytes(16));
        AtomicBoolean chained = new AtomicBoolean();
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.post("/api/v1/services").remoteAddress(ADDRESS).contentType(MediaType.MULTIPART_FORM_DATA)
                .body("binary-photo-bytes-<script>-not-really-html-" + "x".repeat(100)));

        filter().filter(exchange, recording(chained)).block();

        assertThat(chained).isTrue();
    }

    @Test
    void detectMode_logsButLetsThrough_andNeverBans() {
        properties.setMode(WafProperties.Mode.DETECT);
        AtomicBoolean chained = new AtomicBoolean();
        MockServerWebExchange exchange = MockServerWebExchange.from(
                from(MockServerHttpRequest.get("/api/v1/services?file=../../etc/passwd")));

        filter().filter(exchange, recording(chained)).block();

        assertThat(chained).isTrue();
        verify(banStore, never()).recordStrike(anyString());
        verify(banStore, never()).banSecondsRemaining(anyString());
        assertThat(meters.find(WafWebFilter.METRIC).tag("action", "detect").counter()).isNotNull();
    }

    @Test
    void healthProbe_isExcluded() {
        AtomicBoolean chained = new AtomicBoolean();
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/actuator/health/readiness").header(HttpHeaders.USER_AGENT, "nikto"));

        filter().filter(exchange, recording(chained)).block();

        assertThat(chained).isTrue();
    }

    @Test
    void prometheusScrape_isExcluded() {
        AtomicBoolean chained = new AtomicBoolean();
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/actuator/prometheus").remoteAddress(ADDRESS));

        filter().filter(exchange, recording(chained)).block();

        assertThat(chained).isTrue();
        verify(banStore, never()).banSecondsRemaining(anyString());
    }

    @Test
    void downstreamDataBufferLimitException_isPropagatedNotMaskedAsWaf413() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/v1/services")
                        .remoteAddress(ADDRESS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"title\":\"Servicio válido\"}"));
        WebFilterChain failingChain = ex -> Mono.error(
                new org.springframework.core.io.buffer.DataBufferLimitException("downstream limit"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> filter().filter(exchange, failingChain).block())
                .isInstanceOf(org.springframework.core.io.buffer.DataBufferLimitException.class);
        assertThat(exchange.getResponse().getStatusCode()).isNull();
        assertThat(meters.find(WafWebFilter.METRIC).tag("rule", "920300").counter()).isNull();
    }
}
