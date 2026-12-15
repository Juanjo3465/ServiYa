package com.parosurvivors.serviya.shared.cache;

/**
 * Nombres y claves canónicas de cachés compartidos entre módulos (F6-07, F6-20, F6-21).
 * Evita strings mágicos duplicados al coordinar evictions cross-módulo.
 */
public final class CacheNames {

    private CacheNames() {}

    public static final String PLATFORM_STATS = "platform-stats";
    public static final String PLATFORM_STATS_KEY = "summary";

    public static final String CATEGORIES = "categories";
    public static final String CATEGORIES_KEY = "all";

    public static final String SERVICE_FEEDBACK_TAGS = "service-feedback-tags";
    public static final String CLIENT_FEEDBACK_TAGS = "client-feedback-tags";
    public static final String TAGS_KEY = "all";

    public static final String GEOCODING = "geocoding";

    public static final String OFFERER_SUMMARY = "offerer-summary";
    public static final String SERVICE_DETAIL = "service-detail";
}
