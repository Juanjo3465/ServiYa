package com.parosurvivors.gateway.ratelimit;

/**
 * Resultado de consumir cuota: si se permite y, si no, cuántos segundos esperar (cabecera Retry-After).
 *
 * <p>{@code remaining}/{@code limit} son los tokens que quedan en el balde y su capacidad, tal como los devuelve
 * el script Lua. Alimentan las cabeceras {@code RateLimit-*} y el <b>throttling</b> ({@link AdaptiveThrottle}):
 * cuanto más vacío está el balde, más se frena la petición antes de llegar al 429. {@code -1} = desconocido
 * (limitador deshabilitado o fail-open por caída de Redis): sin throttling ni cabeceras.</p>
 */
public record RateLimitDecision(boolean allowed, long retryAfterSeconds, long remaining, long limit) {

    public static final long UNKNOWN = -1L;

    public static RateLimitDecision allow() {
        return new RateLimitDecision(true, 0L, UNKNOWN, UNKNOWN);
    }

    public static RateLimitDecision allow(long remaining, long limit) {
        return new RateLimitDecision(true, 0L, remaining, limit);
    }

    public static RateLimitDecision rejected(long retryAfterSeconds) {
        return new RateLimitDecision(false, retryAfterSeconds, UNKNOWN, UNKNOWN);
    }

    public static RateLimitDecision rejected(long retryAfterSeconds, long limit) {
        return new RateLimitDecision(false, retryAfterSeconds, 0L, limit);
    }

    public boolean hasQuotaInfo() {
        return remaining >= 0 && limit > 0;
    }
}
