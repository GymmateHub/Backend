package com.gymmate.identity.internal.infrastructure.security;

import tools.jackson.databind.ObjectMapper;
import com.gymmate.shared.dto.ApiResponse;
import com.gymmate.identity.internal.application.JwtService;
import com.gymmate.identity.internal.application.RateLimitingService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UriUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

// src/main/java/com/gymmate/shared/security/filter/RateLimitingFilter.java
@Component
@Order(2)
@Slf4j
@RequiredArgsConstructor
public class RateLimitingFilter extends OncePerRequestFilter {

  private final RateLimitingService rateLimitingService;
  private final ObjectMapper objectMapper;
  private final JwtService jwtService;

  @Override
  protected void doFilterInternal(HttpServletRequest request,
                                  HttpServletResponse response,
                                  FilterChain filterChain) throws ServletException, IOException {

    // Decoded, as Spring routes it: limits are looked up by exact path, so the raw URI would let
    // "/api/auth/logi%6e" reach the login endpoint under the much looser default limit.
    String endpoint = UriUtils.decode(request.getRequestURI(), StandardCharsets.UTF_8);
    String clientIp = getClientIpAddress(request);
    String identifier = getIdentifier(request);

    if (!rateLimitingService.isAllowed(identifier, endpoint, clientIp)) {
      handleRateLimitExceeded(response, endpoint, identifier, clientIp);
      return;
    }

    // Add rate limit headers
    long remaining = rateLimitingService.getRemainingRequests(identifier, endpoint, clientIp);
    int limit = rateLimitingService.getLimitForEndpoint(endpoint);
    response.setHeader("X-RateLimit-Remaining", String.valueOf(remaining));
    response.setHeader("X-RateLimit-Limit", String.valueOf(limit));

    filterChain.doFilter(request, response);
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    String path = request.getRequestURI();
    return path.startsWith("/actuator/health") ||
      path.startsWith("/actuator/info") ||
      path.startsWith("/scalar.html") ||
      path.startsWith("/v3/api-docs");
  }

  private String getIdentifier(HttpServletRequest request) {
    // Try to get user ID from a valid access JWT
    String authHeader = request.getHeader("Authorization");
    if (authHeader != null && authHeader.startsWith("Bearer ")) {
      String token = authHeader.substring(7);
      if (jwtService.validateAccessToken(token)) {
        String userId = extractUserIdFromToken(token);
        if (userId != null) {
          return userId;
        }
      }
    }

    // Fall back to IP address
    return getClientIpAddress(request);
  }

  private String getClientIpAddress(HttpServletRequest request) {
    // Rely on request.getRemoteAddr() (populated from trusted proxies when server.forward-headers-strategy=framework)
    return request.getRemoteAddr();
  }

  private void handleRateLimitExceeded(HttpServletResponse response,
                                       String endpoint,
                                       String identifier,
                                       String clientIp) throws IOException {
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());

    ApiResponse<?> apiResponse = ApiResponse.error(
      "Rate limit exceeded. Please try again later.");

    objectMapper.writeValue(response.getWriter(), apiResponse);

    log.warn("Rate limit exceeded - Endpoint: {}, Identifier: {}, IP: {}",
      endpoint, identifier, clientIp);
  }

  private String extractUserIdFromToken(String token) {
    try {
      return jwtService.extractUserId(token).toString();
    } catch (Exception e) {
      log.debug("Failed to extract user ID from token for rate limiting");
      return null;
    }
  }
}
