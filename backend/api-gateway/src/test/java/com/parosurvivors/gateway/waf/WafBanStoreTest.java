package com.parosurvivors.gateway.waf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

/** Baneo por reincidencia en redis-coord: claves rl:v1:{ip:..}:waf-*, mapeo del script y fail-open. */
@ExtendWith(MockitoExtension.class)
class WafBanStoreTest {

    @Mock private ReactiveStringRedisTemplate redis;

    private WafBanStore store() {
        return new WafBanStore(redis, CircuitBreaker.ofDefaults("test"), new SimpleMeterRegistry(),
                new WafProperties().getAutoBan());
    }

    @Test
    void keysFollowTheRateLimitConvention_andShareTheHashTag() {
        assertThat(WafBanStore.key("1.2.3.4", WafBanStore.STRIKES_POLICY)).isEqualTo("rl:v1:{ip:1.2.3.4}:waf-strikes");
        assertThat(WafBanStore.key("1.2.3.4", WafBanStore.BAN_POLICY)).isEqualTo("rl:v1:{ip:1.2.3.4}:waf-ban");
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void recordStrike_reportsBan_whenScriptSaysBanned() {
        doReturn(Flux.just(List.of(1L, 5L, 999L))).when(redis)
                .execute(any(RedisScript.class), anyList(), anyList());

        StepVerifier.create(store().recordStrike("1.2.3.4")).expectNext(true).verifyComplete();
        verify(redis).execute(any(RedisScript.class),
                eq(List.of("rl:v1:{ip:1.2.3.4}:waf-strikes", "rl:v1:{ip:1.2.3.4}:waf-ban")), anyList());
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void recordStrike_failsOpen_whenRedisIsDown() {
        doReturn(Flux.error(new RuntimeException("redis-coord caído"))).when(redis)
                .execute(any(RedisScript.class), anyList(), anyList());

        StepVerifier.create(store().recordStrike("1.2.3.4")).expectNext(false).verifyComplete();
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void banCheck_returnsRemainingSeconds_orZero() {
        doReturn(Flux.just(120_000L)).when(redis).execute(any(RedisScript.class),
                eq(List.of("rl:v1:{ip:1.2.3.4}:waf-ban")), anyList());
        doReturn(Flux.just(0L)).when(redis).execute(any(RedisScript.class),
                eq(List.of("rl:v1:{ip:5.6.7.8}:waf-ban")), anyList());

        StepVerifier.create(store().banSecondsRemaining("1.2.3.4")).expectNext(120L).verifyComplete();
        StepVerifier.create(store().banSecondsRemaining("5.6.7.8")).expectNext(0L).verifyComplete();
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void banCheck_failsOpen_whenRedisIsDown() {
        doReturn(Flux.error(new RuntimeException("down"))).when(redis)
                .execute(any(RedisScript.class), anyList(), anyList());

        StepVerifier.create(store().banSecondsRemaining("1.2.3.4")).expectNext(0L).verifyComplete();
    }
}
