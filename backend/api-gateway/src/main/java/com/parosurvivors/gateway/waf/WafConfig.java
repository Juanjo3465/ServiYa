package com.parosurvivors.gateway.waf;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.parosurvivors.gateway.edge.ClientIpResolver;
import com.parosurvivors.gateway.error.GatewayErrorWriter;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;

/** Ensamblado del WAF: reglas, almacén de baneos (redis-coord, mismo breaker) y el WebFilter. */
@Configuration
@EnableConfigurationProperties(WafProperties.class)
public class WafConfig {

    @Bean
    public WafInspector wafInspector(WafProperties properties, ObjectMapper objectMapper) {
        return new WafInspector(properties, objectMapper);
    }

    @Bean
    public WafBanStore wafBanStore(ReactiveStringRedisTemplate redis, CircuitBreaker redisCoordCircuitBreaker,
                                   MeterRegistry meters, WafProperties properties) {
        return new WafBanStore(redis, redisCoordCircuitBreaker, meters, properties.getAutoBan());
    }

    @Bean
    public WafWebFilter wafWebFilter(WafProperties properties, WafInspector inspector, WafBanStore banStore,
                                     ClientIpResolver ipResolver, GatewayErrorWriter errorWriter,
                                     MeterRegistry meters) {
        return new WafWebFilter(properties, inspector, banStore, ipResolver, errorWriter, meters);
    }
}
