package com.akshat.ledgercore.security;

import java.io.IOException;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;

@Configuration(proxyBeanMethods = false)
public class ApiSecurityConfiguration {
    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, JdbcTemplate jdbc) throws Exception {
        // Header-only bearer auth; no ambient browser credential mechanisms.
        return http
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .headers(headers -> headers.contentSecurityPolicy(csp -> csp.policyDirectives(
                        "default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; "
                                + "img-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'")))
                .addFilterBefore(new BearerAuthenticationFilter(jdbc), AnonymousAuthenticationFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/dashboard/index.html",
                                "/dashboard/app.mjs", "/dashboard/styles.css", "/dashboard/model.mjs").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/session").hasAnyRole("USER","ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/v1/accounts", "/api/v1/transfers").hasRole("USER")
                        .requestMatchers(HttpMethod.GET, "/api/v1/accounts", "/api/v1/accounts/*",
                                "/api/v1/accounts/*/transactions", "/api/v1/transactions/*",
                                "/api/v1/transactions/*/journal").hasRole("USER")
                        .requestMatchers(HttpMethod.POST, "/api/v1/admin/funding",
                                "/api/v1/admin/reversals").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/v1/admin/reconciliation", "/api/v1/admin/outbox", "/api/v1/admin/outbox/events").hasRole("ADMIN")
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) -> {
                            if (request.getServletPath().startsWith("/api/v1/")) unauthorized(response);
                            else error(response, 403, "FORBIDDEN");
                        })
                        .accessDeniedHandler((request, response, exception) -> error(response, 403, "FORBIDDEN")))
                .build();
    }

    static void unauthorized(HttpServletResponse response) throws IOException {
        response.setHeader("WWW-Authenticate", "Bearer");
        error(response, 401, "UNAUTHENTICATED");
    }

    static void error(HttpServletResponse response, int status, String code) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setHeader("Cache-Control", "no-store");
        response.getWriter().write("{\"code\":\"" + code + "\"}");
    }
}
