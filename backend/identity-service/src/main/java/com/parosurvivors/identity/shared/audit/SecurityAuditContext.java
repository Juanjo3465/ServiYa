package com.parosurvivors.identity.shared.audit;

/** Contexto por hilo de la petición HTTP para enriquecer los eventos de auditoría (IP, UA, correlationId). */
public final class SecurityAuditContext {

    private static final ThreadLocal<Context> CURRENT = new ThreadLocal<>();

    private record Context(String ip, String userAgent, String correlationId) {
    }

    private SecurityAuditContext() {
    }

    public static void set(String ip, String userAgent, String correlationId) {
        CURRENT.set(new Context(truncate(ip, 64), truncate(userAgent, 400), truncate(correlationId, 64)));
    }

    public static String ip() {
        Context ctx = CURRENT.get();
        return ctx != null ? ctx.ip() : null;
    }

    public static String userAgent() {
        Context ctx = CURRENT.get();
        return ctx != null ? ctx.userAgent() : null;
    }

    public static String correlationId() {
        Context ctx = CURRENT.get();
        return ctx != null ? ctx.correlationId() : null;
    }

    public static void clear() {
        CURRENT.remove();
    }

    private static String truncate(String value, int max) {
        if (value == null || value.length() <= max) {
            return value;
        }
        return value.substring(0, max);
    }
}
