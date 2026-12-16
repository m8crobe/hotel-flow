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
import java.util.List;

@Configuration
class OpsAdminSecurity {
    @Bean
    @Order(1)
    SecurityFilterChain opsChain(HttpSecurity http, AdminAuthenticator auth) throws Exception {
        return ApiSecurity.headers(http).securityMatcher("/api/ops-admin/**")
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
                                String key = req.getHeader("X-Ops-Admin-Key");
                                int status = auth.check(History.hash(req.getRemoteAddr()), key);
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

@Component
class AdminAuthenticator {
    private final byte[] expected;
    private final boolean enabled;
    private final AdminAttempts attempts;
    private final AiMapper audit;

    AdminAuthenticator(
            @Value("${OPS_ADMIN_KEY:}") String key, AdminAttempts attempts, AiMapper audit) {
        expected = digest(key);
        enabled = !key.isBlank();
        this.attempts = attempts;
        this.audit = audit;
    }

    private byte[] digest(String value) {
        return History.hash(value).getBytes(StandardCharsets.US_ASCII);
    }

    @Transactional
    int check(String ip, String key) {
        if (!enabled) return 403;
        attempts.init(ip);
        if (attempts.blocked(ip)) {
            audit.audit(null, "ADMIN_BLOCKED");
            return 429;
        }
        boolean ok = MessageDigest.isEqual(expected, digest(key == null ? "" : key));
        attempts.record(ip, ok);
        audit.audit(null, ok ? "ADMIN_AUTHENTICATED" : "ADMIN_DENIED");
        return ok ? 200 : 403;
    }
}
