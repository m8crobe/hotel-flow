package com.hotelflow;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.security.SecurityScheme;

import jakarta.servlet.*;
import jakarta.servlet.http.*;

import org.springframework.context.annotation.*;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

@Configuration
@SecurityScheme(name = "sandbox", type = SecuritySchemeType.HTTP, scheme = "bearer")
@OpenAPIDefinition(
        info =
                @Info(
                        title = "HotelFlow AX",
                        version = "1",
                        description =
                                "POST /api/sandboxes 실행 후 응답 token만 Authorize에 입력하세요. "
                                        + "변경 요청마다 고유한 Idempotency-Key를 사용하고 재시도할 때만 같은 키를 사용하세요. "
                                        + "기본 시각은 서울 2026-06-18 15:00입니다."))
class ApiSecurity {
    @Bean
    SecurityFilterChain security(HttpSecurity http, SandboxService sessions) throws Exception {
        // Only explicit bearer headers authenticate these endpoints. Cookies are never accepted.
        return http.sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(csrf -> csrf.ignoringRequestMatchers("/api/**"))
                .addFilterBefore(
                        new OncePerRequestFilter() {
                            @Override
                            protected void doFilterInternal(
                                    HttpServletRequest req,
                                    HttpServletResponse res,
                                    FilterChain chain)
                                    throws ServletException, IOException {
                                String header = req.getHeader("Authorization");
                                if (header != null && header.startsWith("Bearer ")) {
                                    String s = sessions.authenticate(header.substring(7));
                                    if (s != null)
                                        SecurityContextHolder.getContext()
                                                .setAuthentication(
                                                        new UsernamePasswordAuthenticationToken(
                                                                s, null, List.of()));
                                }
                                chain.doFilter(req, res);
                            }
                        },
                        UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(
                        auth ->
                                auth.requestMatchers(
                                                HttpMethod.GET,
                                                "/api/health",
                                                "/v3/api-docs/**",
                                                "/swagger-ui/**",
                                                "/swagger-ui.html")
                                        .permitAll()
                                        .requestMatchers(HttpMethod.POST, "/api/sandboxes")
                                        .permitAll()
                                        .requestMatchers(
                                                "/api/sandboxes/current",
                                                "/api/reservations",
                                                "/api/reservations/**",
                                                "/api/walk-ins",
                                                "/api/availability",
                                                "/api/operations/**",
                                                "/api/simulation/advance")
                                        .authenticated()
                                        .anyRequest()
                                        .denyAll())
                .build();
    }
}
