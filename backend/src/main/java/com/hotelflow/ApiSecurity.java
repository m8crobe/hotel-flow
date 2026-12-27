package com.hotelflow;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeIn;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.security.SecurityScheme;

import jakarta.servlet.*;
import jakarta.servlet.http.*;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.stereotype.Component;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

@Configuration
@SecurityScheme(
        name = "sandbox",
        type = SecuritySchemeType.APIKEY,
        in = SecuritySchemeIn.HEADER,
        paramName = "X-Sandbox-Token")
@OpenAPIDefinition(
        info =
                @Info(
                        title = "HotelFlow AX",
                        version = "1",
                        description =
                                "POST /api/sandboxes 실행 후 응답 token을 Authorize에 입력하세요."
                                    + " X-Sandbox-Token 헤더로 전송되며 마지막 활동 후 14일간 유지됩니다. 변경 요청마다 고유한"
                                    + " Idempotency-Key를 사용하고 재시도할 때만 같은 키를 사용하세요. 기본 시각은 서울"
                                    + " 2026-06-18 15:00입니다."))
class ApiSecurity {
    static HttpSecurity headers(HttpSecurity http) throws Exception {
        return http.headers(
                h ->
                        h.contentTypeOptions(c -> {})
                                .frameOptions(frame -> frame.deny())
                                .referrerPolicy(
                                        r ->
                                                r.policy(
                                                        ReferrerPolicyHeaderWriter.ReferrerPolicy
                                                                .NO_REFERRER))
                                .permissionsPolicyHeader(
                                        p ->
                                                p.policy(
                                                        "camera=(), microphone=(), geolocation=()"))
                                .contentSecurityPolicy(
                                        c ->
                                                c.policyDirectives(
                                                        "default-src 'self'; img-src 'self' data:;"
                                                            + " object-src 'none'; frame-ancestors"
                                                            + " 'none'; base-uri 'self'")));
    }

    private UrlBasedCorsConfigurationSource cors(List<String> origins) {
        var policy = new CorsConfiguration();
        for (String origin : origins) {
            if (origin.isBlank()) continue;
            var uri = java.net.URI.create(origin);
            if (uri.getHost() == null
                    || !origin.equals("https://" + uri.getRawAuthority())
                    || uri.getUserInfo() != null
                    || origin.contains("*")
                    || origin.contains(","))
                throw new IllegalArgumentException("CORS requires exact HTTPS origins");
            policy.addAllowedOrigin(origin);
        }
        policy.setAllowedMethods(List.of("GET", "POST", "PATCH"));
        policy.setAllowedHeaders(
                List.of("Content-Type", "X-Sandbox-Token", "Idempotency-Key", "Last-Event-ID"));
        policy.setMaxAge(600L);
        var source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", policy);
        return source;
    }

    @Bean
    SecurityFilterChain security(
            HttpSecurity http,
            SandboxService sessions,
            ObjectMapper json,
            @Value("${FRONTEND_ORIGINS:}") List<String> origins,
            @Value("${springdoc.api-docs.enabled:true}") boolean docsEnabled,
            @Value("${springdoc.swagger-ui.enabled:true}") boolean swaggerEnabled)
            throws Exception {
        // Support old Bearer clients, but never fall back when an explicit token is invalid.
        return headers(http)
                .cors(c -> c.configurationSource(cors(origins)))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(csrf -> csrf.ignoringRequestMatchers("/api/**"))
                .addFilterBefore(
                        new OncePerRequestFilter() {
                            @Override
                            protected void doFilterInternal(
                                    HttpServletRequest req,
                                    HttpServletResponse res,
                                    FilterChain chain)
                                    throws ServletException, IOException {
                                String token = req.getHeader("X-Sandbox-Token");
                                String header = req.getHeader("Authorization");
                                if (token == null
                                        && header != null
                                        && header.startsWith("Bearer ")) {
                                    token = header.substring(7);
                                }
                                if (token != null
                                        && req.getRequestURI().startsWith("/api/")
                                        && !req.getRequestURI().equals("/api/sandboxes")) {
                                    String s;
                                    try {
                                        s = sessions.authenticate(token);
                                    } catch (DataAccessException e) {
                                        // Do not let a failed DB lookup become a 401 on /error
                                        // dispatch.
                                        org.slf4j.LoggerFactory.getLogger(ApiSecurity.class)
                                                .warn(
                                                        "Sandbox lookup unavailable ({})",
                                                        e.getClass().getSimpleName());
                                        res.setStatus(503);
                                        res.setContentType("application/json;charset=UTF-8");
                                        json.writeValue(
                                                res.getOutputStream(),
                                                ApiErrors.body("SANDBOX_UNAVAILABLE"));
                                        return;
                                    }
                                    if (s != null) {
                                        SecurityContextHolder.getContext()
                                                .setAuthentication(
                                                        new UsernamePasswordAuthenticationToken(
                                                                s, null, List.of()));
                                    }
                                }
                                chain.doFilter(req, res);
                            }
                        },
                        UsernamePasswordAuthenticationFilter.class)
                .exceptionHandling(
                        errors ->
                                errors.authenticationEntryPoint(
                                        (req, res, ex) -> {
                                            boolean missing =
                                                    req.getHeader("X-Sandbox-Token") == null
                                                            && req.getHeader("Authorization")
                                                                    == null;
                                            res.setStatus(missing ? 403 : 401);
                                            res.setContentType("application/json;charset=UTF-8");
                                            json.writeValue(
                                                    res.getOutputStream(),
                                                    ApiErrors.body(
                                                            missing
                                                                    ? "SANDBOX_TOKEN_REQUIRED"
                                                                    : "SANDBOX_INVALID_OR_EXPIRED"));
                                        }))
                .authorizeHttpRequests(
                        auth -> {
                            auth.dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ASYNC)
                                    .permitAll()
                                    .requestMatchers(HttpMethod.GET, "/api/health", "/actuator/health")
                                    .permitAll();
                            if (docsEnabled) {
                                auth.requestMatchers(HttpMethod.GET, "/v3/api-docs/**").permitAll();
                            }
                            if (swaggerEnabled) {
                                auth.requestMatchers(
                                                HttpMethod.GET, "/swagger-ui/**", "/swagger-ui.html")
                                        .permitAll();
                            }
                            auth.requestMatchers(HttpMethod.POST, "/api/sandboxes")
                                    .permitAll()
                                    .requestMatchers(
                                            HttpMethod.PATCH,
                                            "/api/sandboxes/current/ai-preference")
                                    .authenticated()
                                    .requestMatchers(
                                            HttpMethod.GET,
                                            "/api/ai/status",
                                            "/api/ai/chat/history")
                                    .authenticated()
                                    .requestMatchers(HttpMethod.POST, "/api/ai/chat")
                                    .authenticated()
                                    .requestMatchers(
                                            "/api/sandboxes/current",
                                            "/api/sandboxes/current/reset",
                                            "/api/sandboxes/current/events/stream",
                                            "/api/reservations",
                                            "/api/reservations/**",
                                            "/api/walk-ins",
                                            "/api/availability",
                                            "/api/rooms/availability",
                                            "/api/rooms/products",
                                            "/api/operations/**",
                                            "/api/simulation/**")
                                    .authenticated()
                                    .anyRequest()
                                    .denyAll();
                        })
                .build();
    }
}

@Component
class TrustedProxyValidator {
    private static final List<String> PUBLIC_PROBE_IPS =
            List.of("8.8.8.8", "1.1.1.1", "93.184.216.34", "2001:4860:4860::8888");

    TrustedProxyValidator(
            @Value("${server.tomcat.remoteip.internal-proxies:(?!)}") String internalProxies) {
        validate(internalProxies);
    }

    static void validate(String internalProxies) {
        if (internalProxies == null || internalProxies.isBlank()) return;
        final Pattern pattern;
        try {
            pattern = Pattern.compile(internalProxies);
        } catch (PatternSyntaxException e) {
            throw new IllegalArgumentException(
                    "TRUSTED_PROXY_REGEX must be a valid regular expression", e);
        }
        for (String publicIp : PUBLIC_PROBE_IPS) {
            if (pattern.matcher(publicIp).matches()) {
                throw new IllegalStateException(
                        "TRUSTED_PROXY_REGEX must not match public internet IP addresses");
            }
        }
    }
}
