package com.parosurvivors.gateway.waf;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * Configuración del WAF del borde ({@code serviya.waf}). Todo es ajustable por entorno sin recompilar.
 *
 * <pre>
 * serviya.waf:
 *   enabled: true
 *   mode: BLOCK            # BLOCK = responde 403; DETECT = solo registra/mide (para afinar falsos positivos)
 *   max-body-size: 256KB   # cuerpos inspeccionables más grandes → 413
 *   auto-ban: { enabled: true, strikes: 5, window: 10m, duration: 15m }
 * </pre>
 */
@ConfigurationProperties("serviya.waf")
public class WafProperties {

    public enum Mode { BLOCK, DETECT }

    private boolean enabled = true;
    private Mode mode = Mode.BLOCK;
    /** Inspeccionar el cuerpo de JSON / form-urlencoded / text. Multipart (subida de fotos) nunca se inspecciona. */
    private boolean inspectBody = true;
    private DataSize maxBodySize = DataSize.ofKilobytes(256);
    /** Campos JSON/form que NO se inspeccionan: las contraseñas pueden contener legítimamente {@code ' " < ;}. */
    private List<String> excludedBodyFields = new ArrayList<>(List.of(
            "password", "currentPassword", "newPassword", "confirmPassword", "oldPassword"));
    /** Fragmentos de User-Agent de escáneres de vulnerabilidades conocidos (comparación sin mayúsculas). */
    private List<String> blockedUserAgents = new ArrayList<>(List.of(
            "sqlmap", "nikto", "nmap", "masscan", "acunetix", "wpscan", "dirbuster", "gobuster",
            "nuclei", "havij", "zgrab", "netsparker", "w3af", "fimap", "openvas"));
    /** Métodos HTTP aceptados en el borde; el resto (TRACE, CONNECT, TRACK…) se bloquea. */
    private List<String> allowedMethods = new ArrayList<>(List.of(
            "GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
    /** Rutas exentas del WAF (prefijos). Por defecto el puerto de gestión interno (health, prometheus). */
    private List<String> excludedPaths = new ArrayList<>(List.of("/actuator/"));
    private AutoBan autoBan = new AutoBan();

    /**
     * Baneo temporal por reincidencia: {@code strikes} bloqueos de la misma IP dentro de {@code window} ⇒ esa IP
     * queda bloqueada {@code duration} para TODAS las rutas. Estado en redis-coord (compartido entre réplicas
     * del gateway y entre active/spare), fail-open si Redis cae.
     */
    public static class AutoBan {
        private boolean enabled = true;
        private int strikes = 5;
        private Duration window = Duration.ofMinutes(10);
        private Duration duration = Duration.ofMinutes(15);

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public int getStrikes() {
            return strikes;
        }

        public void setStrikes(int strikes) {
            this.strikes = strikes;
        }

        public Duration getWindow() {
            return window;
        }

        public void setWindow(Duration window) {
            this.window = window;
        }

        public Duration getDuration() {
            return duration;
        }

        public void setDuration(Duration duration) {
            this.duration = duration;
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Mode getMode() {
        return mode;
    }

    public void setMode(Mode mode) {
        this.mode = mode;
    }

    public boolean isInspectBody() {
        return inspectBody;
    }

    public void setInspectBody(boolean inspectBody) {
        this.inspectBody = inspectBody;
    }

    public DataSize getMaxBodySize() {
        return maxBodySize;
    }

    public void setMaxBodySize(DataSize maxBodySize) {
        this.maxBodySize = maxBodySize;
    }

    public List<String> getExcludedBodyFields() {
        return excludedBodyFields;
    }

    public void setExcludedBodyFields(List<String> excludedBodyFields) {
        this.excludedBodyFields = excludedBodyFields;
    }

    public List<String> getBlockedUserAgents() {
        return blockedUserAgents;
    }

    public void setBlockedUserAgents(List<String> blockedUserAgents) {
        this.blockedUserAgents = blockedUserAgents;
    }

    public List<String> getAllowedMethods() {
        return allowedMethods;
    }

    public void setAllowedMethods(List<String> allowedMethods) {
        this.allowedMethods = allowedMethods;
    }

    public List<String> getExcludedPaths() {
        return excludedPaths;
    }

    public void setExcludedPaths(List<String> excludedPaths) {
        this.excludedPaths = excludedPaths;
    }

    public AutoBan getAutoBan() {
        return autoBan;
    }

    public void setAutoBan(AutoBan autoBan) {
        this.autoBan = autoBan;
    }
}
