package com.hotelflow;

import jakarta.servlet.*;
import jakarta.servlet.http.*;

import org.apache.ibatis.annotations.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

@Configuration
class OpsAdminSecurity {
    @Bean
    @Order(1)
    SecurityFilterChain opsChain(HttpSecurity http, AdminAuthenticator auth) throws Exception {
        return ApiSecurity.headers(http)
                .securityMatcher("/api/ops-admin", "/api/ops-admin/**")
                .sessionManagement(c -> c.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(c -> c.disable())
                .cors(c -> c.disable())
                .addFilterBefore(
                        new OncePerRequestFilter() {
                            @Override
                            protected void doFilterInternal(
                                    HttpServletRequest req,
                                    HttpServletResponse res,
                                    FilterChain chain)
                                    throws IOException, ServletException {
                                res.setHeader("Cache-Control", "no-store");
                                String key = req.getHeader("X-Ops-Admin-Key");
                                int status = auth.check(req.getRemoteAddr(), key);
                                if (status != 200) {
                                    res.setStatus(status);
                                    return;
                                }
                                SecurityContextHolder.getContext()
                                        .setAuthentication(
                                                new UsernamePasswordAuthenticationToken(
                                                        "ops-admin", null, List.of()));
                                chain.doFilter(req, res);
                            }
                        },
                        UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(
                        a ->
                                a.requestMatchers(HttpMethod.GET, "/api/ops-admin/ai/status")
                                        .authenticated()
                                        .requestMatchers(
                                                HttpMethod.POST,
                                                "/api/ops-admin/ai/stop",
                                                "/api/ops-admin/ai/resume",
                                                "/api/ops-admin/ai/credits")
                                        .authenticated()
                                        .anyRequest()
                                        .denyAll())
                .build();
    }
}

@Mapper
interface AdminAttempts {
    @Insert("INSERT INTO hotel.ops_admin_attempt(ip_hash) VALUES(#{ip}) ON CONFLICT DO NOTHING")
    void init(String ip);

    @Select(
            "SELECT coalesce(blocked_until>clock_timestamp(),false) FROM hotel.ops_admin_attempt"
                + " WHERE ip_hash=#{ip} FOR UPDATE")
    boolean blocked(String ip);

    @Update(
            """
UPDATE hotel.ops_admin_attempt SET
    blocked_until=CASE WHEN NOT #{success} AND failures>=4 THEN clock_timestamp()+interval '15 minutes' END,
    failures=CASE WHEN #{success} OR failures>=4 THEN 0 ELSE failures+1 END,updated_at=clock_timestamp()
WHERE ip_hash=#{ip}
""")
    void record(String ip, boolean success);
}

final class AdminIpAllowlist {
    private static final Pattern HEX_GROUP = Pattern.compile("^[0-9a-fA-F]{1,4}$");

    record Range(byte[] network, int prefixBits) {
        boolean matches(byte[] candidate) {
            byte[] target = candidate;
            if (network.length == 4 && target.length == 16 && isIpv4Mapped(target)) {
                target = java.util.Arrays.copyOfRange(target, 12, 16);
            }
            if (target.length != network.length) return false;
            int fullBytes = prefixBits / 8;
            int remBits = prefixBits % 8;
            for (int i = 0; i < fullBytes; i++) {
                if (target[i] != network[i]) return false;
            }
            if (remBits == 0) return true;
            int mask = 0xFF << (8 - remBits);
            return (target[fullBytes] & mask) == (network[fullBytes] & mask);
        }

        private static boolean isIpv4Mapped(byte[] addr) {
            for (int i = 0; i < 10; i++) {
                if (addr[i] != 0) return false;
            }
            return addr[10] == (byte) 0xFF && addr[11] == (byte) 0xFF;
        }
    }

    private final List<Range> ranges;

    AdminIpAllowlist(String spec) {
        List<Range> parsed = new ArrayList<>();
        if (spec != null && !spec.isBlank()) {
            for (String raw : spec.split(",")) {
                String entry = raw.trim();
                if (entry.isEmpty()) continue;
                parsed.add(parseRange(entry));
            }
        }
        this.ranges = List.copyOf(parsed);
    }

    boolean isRestricted() {
        return !ranges.isEmpty();
    }

    boolean allows(String remoteAddr) {
        if (ranges.isEmpty()) return true;
        byte[] addr = parseNumericAddress(remoteAddr);
        if (addr == null) return false;
        for (Range range : ranges) {
            if (range.matches(addr)) return true;
        }
        return false;
    }

    private static Range parseRange(String entry) {
        int slash = entry.indexOf('/');
        String host = slash >= 0 ? entry.substring(0, slash).trim() : entry;
        byte[] address = parseNumericAddress(host);
        if (address == null) {
            throw new IllegalArgumentException(
                    "OPS_ADMIN_ALLOWED_IPS entries must be numeric IP or CIDR values");
        }
        int maxBits = address.length * 8;
        int prefixBits = maxBits;
        if (slash >= 0) {
            try {
                prefixBits = Integer.parseInt(entry.substring(slash + 1).trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(
                        "Invalid CIDR prefix in OPS_ADMIN_ALLOWED_IPS", e);
            }
            if (prefixBits < 0 || prefixBits > maxBits) {
                throw new IllegalArgumentException(
                        "CIDR prefix out of range in OPS_ADMIN_ALLOWED_IPS");
            }
        }
        return new Range(address, prefixBits);
    }

    private static byte[] parseNumericAddress(String ip) {
        if (ip == null) return null;
        String clean = ip.trim();
        int zone = clean.indexOf('%');
        if (zone >= 0) clean = clean.substring(0, zone);
        if (clean.startsWith("[") && clean.endsWith("]")) {
            clean = clean.substring(1, clean.length() - 1);
        }
        if (clean.isEmpty()) return null;
        if (clean.indexOf(':') < 0) return parseIpv4(clean);
        return parseIpv6(clean);
    }

    private static byte[] parseIpv4(String ip) {
        String[] parts = ip.split("\\.", -1);
        if (parts.length != 4) return null;
        byte[] octets = new byte[4];
        for (int i = 0; i < 4; i++) {
            String part = parts[i];
            if (part.isEmpty() || part.length() > 3) return null;
            for (int j = 0; j < part.length(); j++) {
                char c = part.charAt(j);
                if (c < '0' || c > '9') return null;
            }
            int val = Integer.parseInt(part);
            if (val < 0 || val > 255) return null;
            octets[i] = (byte) val;
        }
        return octets;
    }

    private static byte[] parseIpv6(String ip) {
        int doubleColon = ip.indexOf("::");
        if (doubleColon >= 0 && ip.indexOf("::", doubleColon + 2) >= 0) return null;
        String leftPart = doubleColon >= 0 ? ip.substring(0, doubleColon) : ip;
        String rightPart = doubleColon >= 0 ? ip.substring(doubleColon + 2) : "";

        // Reject stray single leading or trailing colons.
        if (leftPart.startsWith(":")
                || leftPart.endsWith(":")
                || rightPart.startsWith(":")
                || rightPart.endsWith(":")) {
            return null;
        }

        List<Integer> leftGroups = parseIpv6Groups(leftPart, doubleColon < 0);
        if (leftGroups == null) return null;
        List<Integer> rightGroups = parseIpv6Groups(rightPart, true);
        if (rightGroups == null) return null;

        int total = leftGroups.size() + rightGroups.size();
        if (doubleColon < 0 ? total != 8 : total >= 8) return null;

        byte[] bytes = new byte[16];
        int idx = 0;
        for (int g : leftGroups) {
            bytes[idx++] = (byte) (g >>> 8);
            bytes[idx++] = (byte) g;
        }
        int missing = 8 - total;
        idx += missing * 2;
        for (int g : rightGroups) {
            bytes[idx++] = (byte) (g >>> 8);
            bytes[idx++] = (byte) g;
        }
        return bytes;
    }

    private static List<Integer> parseIpv6Groups(String segment, boolean allowTrailingIpv4) {
        List<Integer> groups = new ArrayList<>();
        if (segment.isEmpty()) return groups;
        String[] parts = segment.split(":", -1);
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            if (part.indexOf('.') >= 0) {
                if (!allowTrailingIpv4 || i != parts.length - 1) return null;
                byte[] v4 = parseIpv4(part);
                if (v4 == null) return null;
                groups.add(((v4[0] & 0xFF) << 8) | (v4[1] & 0xFF));
                groups.add(((v4[2] & 0xFF) << 8) | (v4[3] & 0xFF));
            } else {
                if (!HEX_GROUP.matcher(part).matches()) return null;
                groups.add(Integer.parseInt(part, 16));
            }
        }
        return groups;
    }
}

@Component
class AdminAuthenticator {
    private final byte[] expected;
    private final boolean routeEnabled;
    private final boolean keyConfigured;
    private final AdminIpAllowlist allowlist;
    private final AdminAttempts attempts;
    private final AiMapper audit;

    AdminAuthenticator(
            @Value("${hotel.ops-admin.enabled:true}") boolean routeEnabled,
            @Value("${hotel.ops-admin.allowed-ips:}") String allowedIps,
            @Value("${OPS_ADMIN_KEY:}") String key,
            AdminAttempts attempts,
            AiMapper audit) {
        this.routeEnabled = routeEnabled;
        this.allowlist = new AdminIpAllowlist(allowedIps);
        this.expected = digest(key == null ? "" : key);
        this.keyConfigured = key != null && !key.isBlank();
        this.attempts = attempts;
        this.audit = audit;
    }

    private byte[] digest(String value) {
        return History.hash(value).getBytes(StandardCharsets.US_ASCII);
    }

    @Transactional
    int check(String remoteAddr, String key) {
        if (!routeEnabled) return 404;
        if (!keyConfigured) return 403;
        if (allowlist.isRestricted() && !allowlist.allows(remoteAddr)) {
            audit.audit(null, "ADMIN_IP_DENIED");
            return 403;
        }
        String ipHash = History.hash(remoteAddr == null ? "" : remoteAddr);
        attempts.init(ipHash);
        if (attempts.blocked(ipHash)) {
            audit.audit(null, "ADMIN_BLOCKED");
            return 429;
        }
        boolean ok = MessageDigest.isEqual(expected, digest(key == null ? "" : key));
        attempts.record(ipHash, ok);
        audit.audit(null, ok ? "ADMIN_AUTHENTICATED" : "ADMIN_DENIED");
        return ok ? 200 : 403;
    }
}
