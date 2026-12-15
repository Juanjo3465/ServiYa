package com.parosurvivors.gateway.edge;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

/**
 * Resuelve la IP REAL del cliente en el borde. El gateway vive detrás del nginx del frontend (Lab 04), así que
 * {@code getRemoteAddress()} es la IP del contenedor nginx: usarla tal cual hacía que TODOS los anónimos
 * compartieran el mismo balde de rate limiting y que un baneo del WAF bloqueara a todo el mundo.
 *
 * <p>Regla (equivalente a {@code server.forward-headers-strategy=native} del monolito): las cabeceras
 * {@code X-Real-IP}/{@code X-Forwarded-For} solo se creen si el salto inmediato es un <b>proxy de confianza</b>
 * ({@code serviya.edge.trusted-proxies}, por defecto rangos privados/loopback). Si no, se ignoran (serían
 * falsificables con el gateway expuesto directamente).</p>
 * <ol>
 *   <li>{@code X-Real-IP}: nginx la <b>sobrescribe</b> con {@code $remote_addr}, así que no es falsificable a
 *       través del proxy.</li>
 *   <li>{@code X-Forwarded-For}: se recorre de derecha a izquierda saltando proxies de confianza; la primera IP
 *       que no lo es es el cliente.</li>
 * </ol>
 * Solo se aceptan literales IP (nunca nombres: {@link InetAddress#getByName} haría DNS), lo que además evita
 * inyectar texto arbitrario en las claves de Redis.
 */
@Component
public class ClientIpResolver {

    public static final String X_REAL_IP = "X-Real-IP";
    public static final String X_FORWARDED_FOR = "X-Forwarded-For";
    public static final String UNKNOWN = "unknown";

    private static final Pattern IPV4 = Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}$");
    private static final Pattern IPV6 = Pattern.compile("^[0-9a-fA-F:.]*:[0-9a-fA-F:.]*$");

    private final List<Cidr> trustedProxies;

    public ClientIpResolver(
            @Value("${serviya.edge.trusted-proxies:10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,127.0.0.0/8,::1/128,fc00::/7}")
            List<String> trustedProxies) {
        List<Cidr> parsed = new ArrayList<>();
        for (String cidr : trustedProxies) {
            if (cidr != null && !cidr.isBlank()) {
                parsed.add(Cidr.parse(cidr.trim()));
            }
        }
        this.trustedProxies = List.copyOf(parsed);
    }

    public String resolve(ServerWebExchange exchange) {
        InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
        String remoteIp = (remote != null && remote.getAddress() != null)
                ? remote.getAddress().getHostAddress()
                : null;
        if (remoteIp == null) {
            return UNKNOWN;
        }
        if (!isTrusted(remoteIp)) {
            return remoteIp; // cliente directo: sus cabeceras X-* no se creen
        }
        var headers = exchange.getRequest().getHeaders();
        String realIp = headers.getFirst(X_REAL_IP);
        if (realIp != null && isIpLiteral(realIp.trim())) {
            return realIp.trim();
        }
        String forwarded = headers.getFirst(X_FORWARDED_FOR);
        if (forwarded != null && !forwarded.isBlank()) {
            String[] hops = forwarded.split(",");
            String leftmostValid = null;
            for (int i = hops.length - 1; i >= 0; i--) {
                String hop = hops[i].trim();
                if (!isIpLiteral(hop)) {
                    break; // cadena corrupta: no se sigue confiando más a la izquierda
                }
                leftmostValid = hop;
                if (!isTrusted(hop)) {
                    return hop;
                }
            }
            if (leftmostValid != null) {
                return leftmostValid; // todos los saltos son internos (p. ej. cliente en la LAN)
            }
        }
        return remoteIp;
    }

    boolean isTrusted(String ip) {
        InetAddress address = toAddress(ip);
        if (address == null) {
            return false;
        }
        for (Cidr cidr : trustedProxies) {
            if (cidr.contains(address)) {
                return true;
            }
        }
        return false;
    }

    static boolean isIpLiteral(String value) {
        return value != null && !value.isEmpty() && value.length() <= 45
                && (IPV4.matcher(value).matches() || IPV6.matcher(value).matches())
                && toAddress(value) != null;
    }

    /** Solo literales (IPv4 con puntos o IPv6 con ':'): {@code getByName} no resuelve DNS en ese caso. */
    private static InetAddress toAddress(String ip) {
        if (ip == null || !(IPV4.matcher(ip).matches() || IPV6.matcher(ip).matches())) {
            return null;
        }
        try {
            return InetAddress.getByName(ip);
        } catch (Exception ex) {
            return null;
        }
    }

    /** Bloque CIDR (IPv4 o IPv6). */
    record Cidr(byte[] network, int prefix) {

        static Cidr parse(String text) {
            String[] parts = text.split("/");
            InetAddress address = toAddress(parts[0]);
            if (address == null) {
                throw new IllegalArgumentException("CIDR de proxy de confianza inválido: " + text);
            }
            byte[] bytes = address.getAddress();
            int maxBits = bytes.length * 8;
            int prefix = parts.length > 1 ? Integer.parseInt(parts[1]) : maxBits;
            if (prefix < 0 || prefix > maxBits) {
                throw new IllegalArgumentException("Prefijo CIDR fuera de rango (0.." + maxBits + "): " + text);
            }
            return new Cidr(bytes, prefix);
        }

        boolean contains(InetAddress candidate) {
            byte[] other = candidate.getAddress();
            if (other.length != network.length) {
                return false; // IPv4 vs IPv6
            }
            int fullBytes = prefix / 8;
            for (int i = 0; i < fullBytes; i++) {
                if (other[i] != network[i]) {
                    return false;
                }
            }
            int remainingBits = prefix % 8;
            if (remainingBits == 0) {
                return true;
            }
            int mask = (0xFF << (8 - remainingBits)) & 0xFF;
            return (other[fullBytes] & mask) == (network[fullBytes] & mask);
        }
    }
}
