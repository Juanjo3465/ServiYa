package com.parosurvivors.gateway.ratelimit;

import com.parosurvivors.gateway.ratelimit.GatewayRateLimitProperties.Throttle;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * Throttling integrado con el rate limit (táctica "Manage sampling rate / Limit event response"). Decide, a
 * partir de la {@link RateLimitDecision} del token bucket {@code api-default}, cuánto frenar una petición:
 *
 * <pre>
 *  tokens restantes ▲
 *        capacidad  │  PASA (sin retraso)
 *                   │
 *  soft = cap×ratio ┤─────────────────────────────
 *                   │  THROTTLE: retraso = maxDelay × (1 − restantes/soft)   (lineal, 0 → maxDelay)
 *                 0 ┤─────────────────────────────
 *                   │  RATE LIMIT: 429 + Retry-After
 * </pre>
 *
 * <p>Además lleva la cuenta de peticiones retrasadas en curso: si supera {@code maxConcurrentDelayed}, la
 * petición no se encola, se rechaza (load shedding) — un retraso nunca debe convertirse en una cola infinita.</p>
 */
@Component
public class AdaptiveThrottle {

    static final String METRIC = "gateway.throttle.decision";
    static final String IN_FLIGHT_METRIC = "gateway.throttle.delayed.inflight";

    private final Throttle config;
    private final MeterRegistry meters;
    private final AtomicInteger delayedInFlight = new AtomicInteger();

    public AdaptiveThrottle(GatewayRateLimitProperties properties, MeterRegistry meters) {
        this.config = properties.getThrottle();
        this.meters = meters;
        Gauge.builder(IN_FLIGHT_METRIC, delayedInFlight, AtomicInteger::get)
                .description("Peticiones retrasadas por el throttling ahora mismo")
                .register(meters);
    }

    /** Retraso a aplicar a una petición PERMITIDA por el rate limit ({@link Duration#ZERO} = ninguno). */
    public Duration delayFor(RateLimitDecision decision) {
        if (!config.isEnabled() || !decision.allowed() || !decision.hasQuotaInfo()) {
            return Duration.ZERO;
        }
        double softLimit = decision.limit() * clamp(config.getSoftLimitRatio());
        if (softLimit <= 0 || decision.remaining() >= softLimit) {
            return Duration.ZERO;
        }
        double pressure = 1.0 - (decision.remaining() / softLimit); // 0 (justo en el umbral) .. 1 (balde vacío)
        long delayMs = Math.round(config.getMaxDelay().toMillis() * pressure);
        return delayMs <= 0 ? Duration.ZERO : Duration.ofMillis(delayMs);
    }

    /**
     * Reserva un hueco para retrasar una petición. {@code false} ⇒ ya hay demasiadas esperando: el llamador
     * debe responder 429 en vez de encolar. Cada {@code true} se libera con {@link #release()}.
     */
    public boolean tryAcquireDelaySlot() {
        while (true) {
            int current = delayedInFlight.get();
            if (current >= config.getMaxConcurrentDelayed()) {
                meters.counter(METRIC, "result", "shed").increment();
                return false;
            }
            if (delayedInFlight.compareAndSet(current, current + 1)) {
                meters.counter(METRIC, "result", "delayed").increment();
                return true;
            }
        }
    }

    public void release() {
        delayedInFlight.decrementAndGet();
    }

    int delayedInFlight() {
        return delayedInFlight.get();
    }

    private static double clamp(double ratio) {
        return Math.max(0.0, Math.min(1.0, ratio));
    }
}
