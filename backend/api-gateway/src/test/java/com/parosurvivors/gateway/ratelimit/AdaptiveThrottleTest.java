package com.parosurvivors.gateway.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Curva del throttling: sin freno sobre el umbral, freno lineal debajo, máximo con el balde vacío. */
class AdaptiveThrottleTest {

    private AdaptiveThrottle throttle(boolean enabled, int maxConcurrent) {
        GatewayRateLimitProperties properties = new GatewayRateLimitProperties();
        properties.getThrottle().setEnabled(enabled);
        properties.getThrottle().setSoftLimitRatio(0.25);
        properties.getThrottle().setMaxDelay(Duration.ofMillis(1000));
        properties.getThrottle().setMaxConcurrentDelayed(maxConcurrent);
        return new AdaptiveThrottle(properties, new SimpleMeterRegistry());
    }

    @Test
    void noDelay_aboveSoftLimit() {
        // capacidad 200 ⇒ umbral 50.
        assertThat(throttle(true, 10).delayFor(RateLimitDecision.allow(200, 200))).isZero();
        assertThat(throttle(true, 10).delayFor(RateLimitDecision.allow(50, 200))).isZero();
    }

    @Test
    void linearDelay_belowSoftLimit() {
        AdaptiveThrottle throttle = throttle(true, 10);
        assertThat(throttle.delayFor(RateLimitDecision.allow(25, 200))).isEqualTo(Duration.ofMillis(500));
        assertThat(throttle.delayFor(RateLimitDecision.allow(10, 200))).isEqualTo(Duration.ofMillis(800));
        assertThat(throttle.delayFor(RateLimitDecision.allow(0, 200))).isEqualTo(Duration.ofMillis(1000));
    }

    @Test
    void noDelay_whenQuotaUnknown_disabled_orRejected() {
        // Fail-open por caída de Redis (sin datos del balde): no se inventa un freno.
        assertThat(throttle(true, 10).delayFor(RateLimitDecision.allow())).isZero();
        assertThat(throttle(false, 10).delayFor(RateLimitDecision.allow(0, 200))).isZero();
        // Rechazada: decide el rate limit (429), no el throttling.
        assertThat(throttle(true, 10).delayFor(RateLimitDecision.rejected(3, 200))).isZero();
    }

    @Test
    void delaySlots_areBounded_andReleased() {
        AdaptiveThrottle throttle = throttle(true, 2);
        assertThat(throttle.tryAcquireDelaySlot()).isTrue();
        assertThat(throttle.tryAcquireDelaySlot()).isTrue();
        assertThat(throttle.tryAcquireDelaySlot()).isFalse(); // lleno ⇒ load shedding
        throttle.release();
        assertThat(throttle.tryAcquireDelaySlot()).isTrue();
        assertThat(throttle.delayedInFlight()).isEqualTo(2);
    }
}
