package com.akshat.ledgercore.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Only an explicit Authorization header is a credential; never a cookie or parameter. */
final class BearerAuthenticationFilter extends OncePerRequestFilter {
    // 32 random bytes encoded as 64 lowercase hex characters.
    private static final Pattern TOKEN = Pattern.compile("(?i:Bearer) [0-9a-f]{64}");
    private final JdbcTemplate jdbc;

    BearerAuthenticationFilter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getServletPath().startsWith("/api/v1/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        var headers = Collections.list(request.getHeaders("Authorization"));
        if (headers.isEmpty()) {
            chain.doFilter(request, response);
            return;
        }
        if (headers.size() != 1 || !TOKEN.matcher(headers.getFirst()).matches()) {
            ApiSecurityConfiguration.unauthorized(response);
            return;
        }
        List<ApiPrincipal> matches;
        try {
            matches = jdbc.query("""
                    SELECT id,role FROM api_principal WHERE token_hash=? AND enabled
                    """, (rs, n) -> new ApiPrincipal(rs.getObject("id", UUID.class),
                    ApiPrincipal.Role.valueOf(rs.getString("role"))), hash(headers.getFirst().substring(7)));
        } catch (DataAccessException failure) {
            ApiSecurityConfiguration.error(response, 503, "AUTH_UNAVAILABLE");
            return;
        }
        if (matches.isEmpty()) {
            ApiSecurityConfiguration.unauthorized(response);
            return;
        }
        ApiPrincipal principal = matches.getFirst();
        var authentication = UsernamePasswordAuthenticationToken.authenticated(principal, null,
                List.of(new SimpleGrantedAuthority("ROLE_" + principal.role().name())));
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        chain.doFilter(request, response);
    }

    private static byte[] hash(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }
}
