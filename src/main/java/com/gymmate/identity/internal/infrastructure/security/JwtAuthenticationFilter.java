package com.gymmate.identity.internal.infrastructure.security;

import com.gymmate.shared.multitenancy.TenantContext;
import com.gymmate.shared.security.TenantAwareUserDetails;
import com.gymmate.identity.internal.application.JwtService;
import com.gymmate.identity.internal.domain.User;
import com.gymmate.identity.internal.application.port.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * JWT Authentication Filter.
 * Intercepts requests to validate JWT tokens and set up Spring Security
 * context.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final UserRepository userRepository;

    @Override
    protected void doFilterInternal(HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        try {
            String jwt = extractJwtFromRequest(request);

            if (StringUtils.hasText(jwt) && jwtService.validateAccessToken(jwt)) {
                authenticateUser(jwt);
            } else if (StringUtils.hasText(jwt)) {
                log.warn("Invalid JWT token for request: {} {}", request.getMethod(), request.getRequestURI());
                SecurityContextHolder.clearContext();
            }
        } catch (Exception ex) {
            log.error("Error processing JWT authentication: {}", ex.getMessage());
            SecurityContextHolder.clearContext();
        }

        try {
            filterChain.doFilter(request, response);
        } finally {
            TenantContext.clear();
        }
    }

    private void authenticateUser(String jwt) {
        UUID userId = jwtService.extractUserId(jwt);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalStateException("User not found: " + userId));

        if (!user.isActive()) {
            log.warn("Inactive user attempted to authenticate: {}", userId);
            SecurityContextHolder.clearContext();
            return;
        }

        if (user.isTokenIssuedBeforeCredentialChange(jwtService.extractIssuedAt(jwt))) {
            log.warn("Rejected JWT issued prior to credential change for user: {}", userId);
            SecurityContextHolder.clearContext();
            return;
        }

        TenantAwareUserDetails userDetails = SecurityPrincipals.of(user, jwtService.extractGymId(jwt));
        UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(userDetails, null,
                userDetails.getAuthorities());

        SecurityContextHolder.getContext().setAuthentication(authentication);

        if (user.getOrganisationId() != null) {
            TenantContext.setCurrentTenantId(user.getOrganisationId());
        }
    }

    private String extractJwtFromRequest(HttpServletRequest request) {
        String bearerToken = request.getHeader("Authorization");
        if (StringUtils.hasText(bearerToken) && bearerToken.startsWith("Bearer ")) {
            return bearerToken.substring(7);
        }
        return null;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.equals("/") ||
                path.equals("/error") ||
                path.equals("/api/auth/login") ||
                path.startsWith("/api/auth/register/") ||
                path.startsWith("/api/auth/invite/") ||
                path.startsWith("/api/auth/password-reset/") ||
                path.equals("/api/auth/refresh") ||
                path.startsWith("/api/auth/email-status/") ||
                path.equals("/api/users/register/gym-owner") ||
                path.startsWith("/v3/api-docs") ||
                path.startsWith("/scalar.html") ||
                path.startsWith("/actuator/health") ||
                path.startsWith("/actuator/info") ||
                path.startsWith("/api/webhooks/");
    }
}
