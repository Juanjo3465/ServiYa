package com.parosurvivors.gateway.edge;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

/** IP real del cliente: cabeceras de proxy solo desde proxies de confianza y solo literales IP. */
class ClientIpResolverTest {

    private final ClientIpResolver resolver = new ClientIpResolver(List.of("10.0.0.0/8", "172.16.0.0/12"));

    private String resolve(String remoteIp, String... headers) {
        MockServerHttpRequest.BaseBuilder<?> builder = MockServerHttpRequest.get("/api/v1/services")
                .remoteAddress(new InetSocketAddress(remoteIp, 50000));
        for (int i = 0; i < headers.length; i += 2) {
            builder.header(headers[i], headers[i + 1]);
        }
        return resolver.resolve(MockServerWebExchange.from(builder));
    }

    @Test
    void directClient_headersAreIgnored() {
        // El cliente habla directo con el gateway: no puede elegir su IP falsificando cabeceras.
        assertThat(resolve("203.0.113.7", "X-Real-IP", "1.1.1.1", "X-Forwarded-For", "2.2.2.2"))
                .isEqualTo("203.0.113.7");
    }

    @Test
    void behindTrustedProxy_usesXRealIp() {
        assertThat(resolve("172.18.0.4", "X-Real-IP", "198.51.100.20")).isEqualTo("198.51.100.20");
    }

    @Test
    void behindTrustedProxy_xForwardedFor_rightmostUntrustedWins() {
        // "spoofed" lo puso el cliente; 198.51.100.20 lo añadió nginx; 10.0.0.9 es otro salto interno.
        assertThat(resolve("10.0.0.2", "X-Forwarded-For", "6.6.6.6, 198.51.100.20, 10.0.0.9"))
                .isEqualTo("198.51.100.20");
    }

    @Test
    void nonIpHeaderValues_areRejected() {
        // Nunca un nombre (haría DNS) ni texto arbitrario (acabaría en una clave de Redis).
        assertThat(resolve("10.0.0.2", "X-Real-IP", "evil.example.com")).isEqualTo("10.0.0.2");
        assertThat(resolve("10.0.0.2", "X-Real-IP", "1.2.3.4}:x")).isEqualTo("10.0.0.2");
    }

    @Test
    void cidrMatching() {
        assertThat(resolver.isTrusted("172.31.255.255")).isTrue();
        assertThat(resolver.isTrusted("172.32.0.1")).isFalse();
        assertThat(resolver.isTrusted("10.200.1.1")).isTrue();
        assertThat(resolver.isTrusted("::1")).isFalse();
    }

    @Test
    void invalidCidrPrefix_throwsIllegalArgumentException() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new ClientIpResolver(List.of("10.0.0.0/33")))
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new ClientIpResolver(List.of("10.0.0.0/-1")))
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new ClientIpResolver(List.of("::1/129")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
