package com.parosurvivors.identity.infrastructure.redis;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.SocketOptions;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Conexión a {@code redis-coord} de {@code identity-service} con usuario ACL dedicado
 * {@code svc-identity-coord} (I8A-07, §3.2), validación fail-fast de {@code mode=standalone} (§3.3)
 * y {@link HealthIndicator} por {@code PING} (S2-03).
 */
@Configuration
public class RedisCoordConfig {

    @Bean(name = "coordRedisConnectionFactory")
    public LettuceConnectionFactory coordRedisConnectionFactory(
            @Value("${serviya.redis.coord.mode:standalone}") String mode,
            @Value("${serviya.redis.coord.host:localhost}") String host,
            @Value("${serviya.redis.coord.port:6379}") int port,
            @Value("${serviya.redis.coord.username:svc-identity-coord}") String username,
            @Value("${serviya.redis.coord.password:}") String password,
            @Value("${serviya.redis.coord.ssl:false}") boolean ssl,
            @Value("${serviya.redis.coord.timeout:1s}") Duration timeout,
            @Value("${serviya.redis.coord.connect-timeout:1s}") Duration connectTimeout) {

        if (!"standalone".equalsIgnoreCase(mode)) {
            throw new IllegalStateException(
                    "serviya.redis.coord.mode='" + mode + "' no soportado aún; solo 'standalone' (§3.3).");
        }

        RedisStandaloneConfiguration standalone = new RedisStandaloneConfiguration(host, port);
        if (username != null && !username.isBlank()) {
            standalone.setUsername(username);
        }
        if (password != null && !password.isBlank()) {
            standalone.setPassword(password);
        }

        LettuceClientConfiguration.LettuceClientConfigurationBuilder builder = LettuceClientConfiguration.builder()
                .commandTimeout(timeout)
                .clientName("identity")
                .clientOptions(ClientOptions.builder()
                        .socketOptions(SocketOptions.builder().connectTimeout(connectTimeout).build())
                        .build());
        if (ssl) {
            builder.useSsl();
        }
        return new LettuceConnectionFactory(standalone, builder.build());
    }

    @Bean(name = "coordRedisTemplate")
    public StringRedisTemplate coordRedisTemplate(
            @Qualifier("coordRedisConnectionFactory") LettuceConnectionFactory factory) {
        return new StringRedisTemplate(factory);
    }

    @Bean(name = "redisCoordHealthIndicator")
    public HealthIndicator redisCoordHealthIndicator(
            @Qualifier("coordRedisConnectionFactory") LettuceConnectionFactory factory) {
        return () -> {
            try (RedisConnection conn = factory.getConnection()) {
                String pong = conn.ping();
                return "PONG".equalsIgnoreCase(pong)
                        ? Health.up().withDetail("mode", "standalone").withDetail("ping", pong).build()
                        : Health.down().withDetail("ping", pong).build();
            } catch (RuntimeException ex) {
                return Health.down(ex).withDetail("mode", "standalone").build();
            }
        };
    }
}
