package com.parosurvivors.gateway.waf;

import static com.parosurvivors.gateway.waf.WafRule.Category.COMMAND_INJECTION;
import static com.parosurvivors.gateway.waf.WafRule.Category.JAVA_INJECTION;
import static com.parosurvivors.gateway.waf.WafRule.Category.PATH_TRAVERSAL;
import static com.parosurvivors.gateway.waf.WafRule.Category.PROTOCOL;
import static com.parosurvivors.gateway.waf.WafRule.Category.SENSITIVE_PATH;
import static com.parosurvivors.gateway.waf.WafRule.Category.SQL_INJECTION;
import static com.parosurvivors.gateway.waf.WafRule.Category.XSS;
import static com.parosurvivors.gateway.waf.WafRule.Target.BODY;
import static com.parosurvivors.gateway.waf.WafRule.Target.HEADER;
import static com.parosurvivors.gateway.waf.WafRule.Target.PATH;
import static com.parosurvivors.gateway.waf.WafRule.Target.QUERY;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

/**
 * Motor de reglas del WAF (puro, sin Spring ni I/O: se prueba con tests unitarios). Recibe las partes de la
 * petición, las <b>normaliza</b> (decodificación %XX doble —atrapa el doble encoding—, {@code +} → espacio en
 * query/form, comentarios SQL {@code /*…*&#47;} → espacio) y les pasa las reglas que aplican a cada parte.
 *
 * <p><b>Falsos positivos</b> (la app tiene texto libre: chat, descripciones, reseñas): cada regla declara a qué
 * partes aplica. La inyección de comandos y el path traversal NO se buscan en el cuerpo (un mensaje "hola; cat
 * lovers" o "espera.../" es legítimo); el query se inspecciona <b>parámetro a parámetro</b> (el {@code &}
 * separador no es un "{@code & comando}"); los campos de contraseña no se inspeccionan.</p>
 *
 * <p><b>ReDoS</b>: todos los cuantificadores están acotados ({@code \s{0,10}}, {@code [^>]{0,200}}), porque el
 * WAF evalúa entrada hostil de hasta {@code max-body-size}.</p>
 */
public class WafInspector {

    private static final Set<WafRule.Target> ALL = Set.of(PATH, QUERY, HEADER, BODY);
    private static final Set<WafRule.Target> NO_BODY = Set.of(PATH, QUERY, HEADER);
    private static final Set<WafRule.Target> URL_ONLY = Set.of(PATH, QUERY);
    private static final Pattern SQL_COMMENT = Pattern.compile("/\\*.{0,200}?\\*/");
    /** Cabeceras que no se inspeccionan: credenciales opacas (JWT / cookie de refresh). */
    private static final Set<String> SKIPPED_HEADERS = Set.of("authorization", "cookie");

    /** Reglas por defecto. Numeración inspirada en las familias del OWASP CRS. */
    static final List<WafRule> DEFAULT_RULES = List.of(
            // --- SQL injection (942) ---
            WafRule.of("942100", SQL_INJECTION, ALL,
                    "\\bunion\\s{1,10}(all\\s{1,10}|distinct\\s{1,10})?select\\b"),
            WafRule.of("942110", SQL_INJECTION, ALL,
                    "['\"`]\\s{0,10}\\b(or|and)\\b\\s{1,10}['\"`]?\\w{1,30}['\"`]?\\s{0,10}(=|<|>|\\blike\\b)\\s{0,10}['\"`]?\\w"),
            WafRule.of("942120", SQL_INJECTION, ALL,
                    ";\\s{0,10}(drop|truncate|alter)\\s{1,10}(table|database|schema)\\b"
                            + "|;\\s{0,10}(delete\\s{1,10}from|insert\\s{1,10}into)\\b"
                            + "|;\\s{0,10}exec(ute)?\\s{1,10}(xp_|sp_)"),
            WafRule.of("942130", SQL_INJECTION, ALL, "'\\s{0,10}(--|#)\\s{0,10}$|'\\s{0,10}/\\*"),
            WafRule.of("942140", SQL_INJECTION, ALL,
                    "\\b(sleep|benchmark|pg_sleep)\\s{0,10}\\(\\s{0,10}\\d|\\bwaitfor\\s{1,10}delay\\s{1,10}'"
                            + "|\\bload_file\\s{0,10}\\(|\\binto\\s{1,10}(out|dump)file\\b"),
            WafRule.of("942150", SQL_INJECTION, ALL,
                    "\\binformation_schema\\b|\\bxp_cmdshell\\b|\\bsysobjects\\b|\\bpg_catalog\\b|@@version\\b"),
            // --- XSS (941) ---
            WafRule.of("941100", XSS, ALL, "<\\s{0,10}script\\b"),
            WafRule.of("941110", XSS, ALL, "<[a-z][^>]{0,200}?\\bon[a-z]{3,20}\\s{0,10}="),
            WafRule.of("941120", XSS, ALL,
                    "\\b(javascript|vbscript|livescript)\\s{0,10}:\\s{0,10}[\\w$.]{1,40}\\s{0,10}\\(|\\bdata\\s{0,10}:\\s{0,10}text/html"),
            WafRule.of("941130", XSS, ALL, "<\\s{0,10}(iframe|object|embed|applet|meta|base|svg)\\b"),
            WafRule.of("941140", XSS, ALL,
                    "\\bdocument\\s{0,10}\\.\\s{0,10}(cookie|domain|write)\\b|\\bwindow\\s{0,10}\\.\\s{0,10}location\\b"
                            + "|\\beval\\s{0,10}\\(|\\bstring\\s{0,10}\\.\\s{0,10}fromcharcode\\b"),
            // --- Path traversal / LFI (930) ---
            WafRule.of("930100", PATH_TRAVERSAL, NO_BODY, "\\.\\.[/\\\\]|[/\\\\]\\.\\.(?:[/\\\\]|$)"),
            WafRule.of("930110", PATH_TRAVERSAL, NO_BODY,
                    "/etc/(passwd|shadow|hosts)\\b|\\b(win|boot)\\.ini\\b|c:\\\\windows\\\\|/proc/self/"),
            WafRule.of("930130", SENSITIVE_PATH, Set.of(PATH),
                    "(^|/)\\.(env|git|svn|hg|htaccess|htpasswd|aws|ssh|docker)(/|$)"
                            + "|/(wp-admin|wp-login\\.php|wp-content|phpmyadmin|xmlrpc\\.php|cgi-bin|server-status)\\b"
                            + "|\\.(php\\d?|aspx?|jsp|cgi|bak|sql|swp)$"),
            // --- Command injection / RCE (932): solo en la URL (en headers el ';' de User-Agent y el '&' de
            //     Referer serían falsos positivos; en el cuerpo, texto libre) ---
            WafRule.of("932100", COMMAND_INJECTION, URL_ONLY,
                    "[;|&`]\\s{0,10}(cat|ls|id|whoami|uname|wget|curl|bash|sh|nc|ncat|rm|chmod|python|perl|powershell)\\b"),
            WafRule.of("932110", COMMAND_INJECTION, URL_ONLY, "\\$\\([^)]{0,100}\\)|`[^`]{1,100}`|\\$\\{ifs\\}"),
            // --- Java / Log4Shell (944) ---
            WafRule.of("944100", JAVA_INJECTION, ALL,
                    "\\$\\{\\s{0,10}(jndi|lower|upper|env|sys|java|ctx|main|::-)"),
            WafRule.of("944110", JAVA_INJECTION, ALL,
                    "\\bjava\\.lang\\.(runtime|processbuilder)\\b|\\bjavax\\.script\\.scriptenginemanager\\b"),
            // --- Protocolo (920): byte nulo y CR/LF ya decodificados (response splitting) ---
            WafRule.of("920100", PROTOCOL, NO_BODY, "[\\x00\\r\\n]"));

    private final List<WafRule> rules;
    private final List<String> blockedUserAgents;
    private final Set<String> allowedMethods;
    private final Set<String> excludedBodyFields;
    private final ObjectMapper objectMapper;

    public WafInspector(WafProperties properties, ObjectMapper objectMapper) {
        this(DEFAULT_RULES, properties, objectMapper);
    }

    WafInspector(List<WafRule> rules, WafProperties properties, ObjectMapper objectMapper) {
        this.rules = List.copyOf(rules);
        this.blockedUserAgents = properties.getBlockedUserAgents().stream()
                .map(ua -> ua.toLowerCase(Locale.ROOT)).toList();
        this.allowedMethods = properties.getAllowedMethods().stream()
                .map(m -> m.toUpperCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());
        this.excludedBodyFields = properties.getExcludedBodyFields().stream()
                .map(f -> f.toLowerCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());
        this.objectMapper = objectMapper;
    }

    /** Inspección de la cabecera de la petición (método, ruta, query, cabeceras). Barata: sin leer el cuerpo. */
    public Optional<WafMatch> inspect(String method, String rawPath, String rawQuery, HttpHeaders headers) {
        if (method == null || !allowedMethods.contains(method.toUpperCase(Locale.ROOT))) {
            return Optional.of(WafMatch.of("920200", PROTOCOL, PATH, "method " + method));
        }
        Optional<WafMatch> match = scanner(headers);
        if (match.isPresent()) {
            return match;
        }
        match = check(PATH, normalize(rawPath, false));
        if (match.isPresent()) {
            return match;
        }
        for (String value : splitParams(rawQuery)) {
            match = check(QUERY, value);
            if (match.isPresent()) {
                return match;
            }
        }
        for (Map.Entry<String, List<String>> header : headers.entrySet()) {
            if (SKIPPED_HEADERS.contains(header.getKey().toLowerCase(Locale.ROOT))) {
                continue;
            }
            for (String value : header.getValue()) {
                match = check(HEADER, normalize(value, false));
                if (match.isPresent()) {
                    return match;
                }
            }
        }
        return Optional.empty();
    }

    /** Inspección del cuerpo ya leído (solo tipos inspeccionables: ver {@link #isInspectable(MediaType)}). */
    public Optional<WafMatch> inspectBody(MediaType contentType, byte[] body) {
        if (body == null || body.length == 0) {
            return Optional.empty();
        }
        String text = new String(body, StandardCharsets.UTF_8);
        if (contentType != null && contentType.isCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED)) {
            for (String value : splitParams(text, excludedBodyFields)) {
                Optional<WafMatch> match = check(BODY, value);
                if (match.isPresent()) {
                    return match;
                }
            }
            return Optional.empty();
        }
        if (contentType != null && isJson(contentType)) {
            try {
                List<String> values = new ArrayList<>();
                collectJsonStrings(objectMapper.readTree(body), values);
                for (String value : values) {
                    Optional<WafMatch> match = check(BODY, value);
                    if (match.isPresent()) {
                        return match;
                    }
                }
                return Optional.empty();
            } catch (Exception malformed) {
                // JSON inválido: lo rechazará el servicio; aquí se inspecciona como texto plano.
            }
        }
        return check(BODY, text);
    }

    public static boolean isInspectable(MediaType contentType) {
        return contentType != null && (isJson(contentType)
                || contentType.isCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED)
                || "text".equalsIgnoreCase(contentType.getType()));
    }

    private static boolean isJson(MediaType contentType) {
        return contentType.isCompatibleWith(MediaType.APPLICATION_JSON)
                || (contentType.getSubtype() != null && contentType.getSubtype().endsWith("+json"));
    }

    private Optional<WafMatch> scanner(HttpHeaders headers) {
        String userAgent = headers.getFirst(HttpHeaders.USER_AGENT);
        if (userAgent == null) {
            return Optional.empty();
        }
        String lower = userAgent.toLowerCase(Locale.ROOT);
        for (String signature : blockedUserAgents) {
            if (lower.contains(signature)) {
                return Optional.of(WafMatch.of("913100", WafRule.Category.SCANNER, HEADER, userAgent));
            }
        }
        return Optional.empty();
    }

    private Optional<WafMatch> check(WafRule.Target target, String value) {
        if (value == null || value.isEmpty()) {
            return Optional.empty();
        }
        String withoutSqlComments = value.contains("/*") ? SQL_COMMENT.matcher(value).replaceAll(" ") : value;
        for (WafRule rule : rules) {
            if (!rule.appliesTo(target)) {
                continue;
            }
            if (rule.pattern().matcher(value).find()
                    || (withoutSqlComments != value && rule.pattern().matcher(withoutSqlComments).find())) {
                return Optional.of(WafMatch.of(rule, target, value));
            }
        }
        return Optional.empty();
    }

    /** Recoge valores de texto (y nombres de campo) del JSON, saltando los campos excluidos (contraseñas). */
    private void collectJsonStrings(JsonNode node, List<String> out) {
        if (node == null) {
            return;
        }
        if (node.isTextual()) {
            out.add(node.textValue());
        } else if (node.isArray()) {
            node.forEach(child -> collectJsonStrings(child, out));
        } else if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                if (excludedBodyFields.contains(field.getKey().toLowerCase(Locale.ROOT))) {
                    continue;
                }
                out.add(field.getKey());
                collectJsonStrings(field.getValue(), out);
            }
        }
    }

    /** Separa {@code a=1&b=2} y devuelve nombres y valores normalizados (con {@code +} → espacio). */
    static List<String> splitParams(String raw) {
        return splitParams(raw, Set.of());
    }

    /** Separa {@code a=1&b=2} y omite los campos cuyo nombre esté en {@code excludedNames} (p. ej. contraseñas). */
    static List<String> splitParams(String raw, Set<String> excludedNames) {
        List<String> values = new ArrayList<>();
        if (raw == null || raw.isEmpty()) {
            return values;
        }
        for (String pair : raw.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            if (eq < 0) {
                values.add(normalize(pair, true));
            } else {
                String name = normalize(pair.substring(0, eq), true);
                if (excludedNames.contains(name.toLowerCase(Locale.ROOT))) {
                    continue;
                }
                values.add(name);
                values.add(normalize(pair.substring(eq + 1), true));
            }
        }
        return values;
    }

    /** Decodificación %XX hasta dos veces (doble encoding) y tolerante a secuencias mal formadas. */
    static String normalize(String raw, boolean plusIsSpace) {
        if (raw == null) {
            return "";
        }
        String value = plusIsSpace ? raw.replace('+', ' ') : raw;
        for (int pass = 0; pass < 2 && value.indexOf('%') >= 0; pass++) {
            value = percentDecode(value);
        }
        return value;
    }

    private static String percentDecode(String value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(value.length());
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < bytes.length; i++) {
            byte b = bytes[i];
            if (b == '%' && i + 2 < bytes.length) {
                int hi = Character.digit(bytes[i + 1], 16);
                int lo = Character.digit(bytes[i + 2], 16);
                if (hi >= 0 && lo >= 0) {
                    out.write((hi << 4) + lo);
                    i += 2;
                    continue;
                }
            }
            out.write(b);
        }
        return out.toString(StandardCharsets.UTF_8);
    }
}
