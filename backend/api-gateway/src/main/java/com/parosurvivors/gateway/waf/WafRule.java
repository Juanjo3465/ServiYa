package com.parosurvivors.gateway.waf;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * Regla del WAF: un patrón (ya compilado, sin mayúsculas) aplicado a ciertas partes de la petición.
 * El {@code id} sigue la numeración de familias del OWASP Core Rule Set para que los logs se lean igual
 * (942 = SQLi, 941 = XSS, 930 = LFI/traversal, 932 = RCE, 944 = Java/Log4Shell, 913 = escáneres, 920 = protocolo).
 */
public record WafRule(String id, Category category, Set<Target> targets, Pattern pattern) {

    public enum Category { SQL_INJECTION, XSS, PATH_TRAVERSAL, COMMAND_INJECTION, JAVA_INJECTION,
        SCANNER, PROTOCOL, SENSITIVE_PATH }

    /** Parte de la petición que inspecciona la regla. */
    public enum Target { PATH, QUERY, HEADER, BODY }

    public static WafRule of(String id, Category category, Set<Target> targets, String regex) {
        return new WafRule(id, category, targets,
                Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE));
    }

    public boolean appliesTo(Target target) {
        return targets.contains(target);
    }
}
