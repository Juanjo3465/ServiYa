package com.parosurvivors.gateway.waf;

/** Resultado positivo del WAF: qué regla saltó, en qué parte de la petición y (recortado) con qué valor. */
public record WafMatch(String ruleId, WafRule.Category category, WafRule.Target target, String sample) {

    private static final int MAX_SAMPLE = 80;

    public static WafMatch of(WafRule rule, WafRule.Target target, String value) {
        return new WafMatch(rule.id(), rule.category(), target, abbreviate(value));
    }

    public static WafMatch of(String ruleId, WafRule.Category category, WafRule.Target target, String value) {
        return new WafMatch(ruleId, category, target, abbreviate(value));
    }

    /** Recorta y quita saltos de línea: el valor va a logs (evita log injection y logs gigantes). */
    private static String abbreviate(String value) {
        if (value == null) {
            return "";
        }
        String clean = value.replaceAll("[\\r\\n\\t]", " ");
        return clean.length() <= MAX_SAMPLE ? clean : clean.substring(0, MAX_SAMPLE) + "…";
    }
}
