package com.parosurvivors.gateway.ratelimit;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Políticas de rate limiting de auth por IP (ventana deslizante) portadas del monolito (T4.9/P3.7). El techo
 * global {@code api-default} lo sigue leyendo {@link ReactiveRedisRateLimiter} por {@code @Value}; aquí solo
 * viven las políticas de {@code /api/v1/auth/**} que mapea {@link AuthRateLimitWebFilter}.
 *
 * <pre>
 * serviya.ratelimit.auth:
 *   login-ip:    { capacity: 10, window: 15m, fail-open: true }
 *   register-ip: { capacity: 5,  window: 60m, fail-open: false }
 * </pre>
 */
@ConfigurationProperties("serviya.ratelimit")
public class GatewayRateLimitProperties {

    /** nombre-de-política → parámetros de la ventana deslizante. */
    private Map<String, SlidingPolicy> auth = new LinkedHashMap<>();

    /** Throttling (frenado progresivo) integrado con el techo global {@code api-default}. */
    private Throttle throttle = new Throttle();

    public Throttle getThrottle() {
        return throttle;
    }

    public void setThrottle(Throttle throttle) {
        this.throttle = throttle;
    }

    public Map<String, SlidingPolicy> getAuth() {
        return auth;
    }

    public void setAuth(Map<String, SlidingPolicy> auth) {
        this.auth = auth;
    }

    /**
     * Throttling sobre el MISMO token bucket del rate limit: cuando al sujeto le quedan menos de
     * {@code softLimitRatio × capacidad} tokens, la petición se retrasa (sin bloquear hilos) de forma lineal
     * hasta {@code maxDelay}; con el balde vacío actúa el rate limit (429). Así el cliente agresivo se
     * "frena" antes de ser cortado, y su propia lentitud deja que el balde se rellene.
     */
    public static class Throttle {
        private boolean enabled = true;
        /** Fracción de la capacidad por debajo de la cual se empieza a frenar (0..1). */
        private double softLimitRatio = 0.25;
        /** Retraso máximo aplicado justo antes de agotar el balde. */
        private Duration maxDelay = Duration.ofMillis(1500);
        /**
         * Máximo de peticiones retrasadas a la vez en esta instancia. Por encima se rechaza al momento con 429
         * (load shedding): el retraso no puede convertirse en una cola sin fondo que agote memoria/conexiones.
         */
        private int maxConcurrentDelayed = 200;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public double getSoftLimitRatio() {
            return softLimitRatio;
        }

        public void setSoftLimitRatio(double softLimitRatio) {
            this.softLimitRatio = softLimitRatio;
        }

        public Duration getMaxDelay() {
            return maxDelay;
        }

        public void setMaxDelay(Duration maxDelay) {
            this.maxDelay = maxDelay;
        }

        public int getMaxConcurrentDelayed() {
            return maxConcurrentDelayed;
        }

        public void setMaxConcurrentDelayed(int maxConcurrentDelayed) {
            this.maxConcurrentDelayed = maxConcurrentDelayed;
        }
    }

    public static class SlidingPolicy {
        /** Máximo de intentos dentro de la ventana. */
        private long capacity;
        /** Tamaño de la ventana deslizante. */
        private Duration window;
        /** OPEN (true): deja pasar si Redis cae. CLOSED (false): rechaza. */
        private boolean failOpen;

        public long getCapacity() {
            return capacity;
        }

        public void setCapacity(long capacity) {
            this.capacity = capacity;
        }

        public Duration getWindow() {
            return window;
        }

        public void setWindow(Duration window) {
            this.window = window;
        }

        public boolean isFailOpen() {
            return failOpen;
        }

        public void setFailOpen(boolean failOpen) {
            this.failOpen = failOpen;
        }
    }
}
