package com.gymmate.identity.internal.application;

import com.gymmate.identity.internal.application.port.TokenBlacklistRepository;
import com.gymmate.identity.internal.domain.User;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * JWT Service for token generation, validation, and claim extraction.
 * Handles both access tokens (short-lived) and refresh tokens (long-lived).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class JwtService {
    private final TokenBlacklistRepository tokenBlacklistRepository;
    @Value("${jwt.secret}")
    private String jwtSecret;
    @Value("${jwt.expiration}") // 15 minutes default
    private long jwtExpiration;
    @Value("${jwt.refresh-expiration}") // 7 days default
    private long refreshExpiration;
    private static final String TOKEN_TYPE_ACCESS = "access";
    private static final String TOKEN_TYPE_REFRESH = "refresh";
    private static final String CLAIM_TOKEN_TYPE = "tokenType";
    // ==================== TOKEN GENERATION ====================

    /**
     * Generate JWT access token from User entity with optional gym context.
     */
    public String generateToken(User user, UUID currentGymId) {
        Map<String, Object> claims = buildBaseClaims(user, TOKEN_TYPE_ACCESS);
        addAccessTokenClaims(claims, user, currentGymId);
        return buildToken(claims, user.getEmail(), jwtExpiration);
    }

    /**
     * Generate JWT access token from User entity without gym context.
     */
    public String generateToken(User user) {
        return generateToken(user, null);
    }

    /**
     * Generate refresh token from User entity.
     */
    public String generateRefreshToken(User user) {
        Map<String, Object> claims = buildBaseClaims(user, TOKEN_TYPE_REFRESH);
        return buildToken(claims, user.getEmail(), refreshExpiration);
    }

    /**
     * Generate short-lived verification token for email verification.
     */
    public String generateVerificationToken(String registrationId, String email, int expiryMinutes) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("registrationId", registrationId);
        claims.put("type", "verification");
        return buildToken(claims, email, expiryMinutes * 60_000L);
    }
    // ==================== TOKEN VALIDATION ====================

    /**
     * Validate token structure, expiration, and blacklist status.
     */
    public boolean validateToken(String token) {
        return validateTokenOfType(token, null);
    }

    /**
     * Validate that {@code token} is a non-blacklisted, unexpired access token.
     */
    public boolean validateAccessToken(String token) {
        return validateTokenOfType(token, TOKEN_TYPE_ACCESS);
    }

    /**
     * Validate that {@code token} is a non-blacklisted, unexpired refresh token.
     */
    public boolean validateRefreshToken(String token) {
        return validateTokenOfType(token, TOKEN_TYPE_REFRESH);
    }

    private boolean validateTokenOfType(String token, String expectedType) {
        try {
            if (isTokenBlacklisted(token)) {
                log.warn("Token is blacklisted");
                return false;
            }
            Claims claims = extractAllClaims(token);
            if (expectedType != null) {
                String actualType = claims.get(CLAIM_TOKEN_TYPE, String.class);
                if (!expectedType.equals(actualType)) {
                    log.warn("Token type mismatch: expected {} but got {}", expectedType, actualType);
                    return false;
                }
            }
            Date exp = claims.getExpiration();
            return exp != null && !exp.before(new Date());
        } catch (Exception e) {
            log.error("Token validation failed: {}", e.getMessage());
            return false;
        }
    }

    /**
     * Validate verification token and extract claims.
     */
    public Claims validateVerificationToken(String token) {
        Claims claims = extractAllClaims(token);
        String type = claims.get("type", String.class);
        if (!"verification".equals(type)) {
            throw new IllegalArgumentException("Invalid token type");
        }
        if (isTokenExpired(token)) {
            throw new IllegalArgumentException("Verification token has expired");
        }
        return claims;
    }

    /**
     * Check if a token is blacklisted.
     */
    public boolean isTokenBlacklisted(String token) {
        return tokenBlacklistRepository.existsByToken(token);
    }

    // ==================== CLAIM EXTRACTION ====================
    public String extractUserName(String token) {
        return extractClaim(token, Claims::getSubject);
    }

    public UUID extractUserId(String token) {
        String userId = extractClaim(token, claims -> claims.get("userId", String.class));
        if (userId == null) {
            userId = extractClaim(token, Claims::getSubject);
        }
        return userId != null ? UUID.fromString(userId) : null;
    }

    /**
     * The gym claim, or null when the token carries no gym. It must not fall back to the
     * {@code tenantId} claim: that holds the organisation id, and treating it as a gym id made
     * gym-scoped inserts (members, leads) fail their gym foreign key with an HTTP 500.
     */
    public UUID extractGymId(String token) {
        return parseUuid(extractClaim(token, claims -> claims.get("gymId", String.class)));
    }

    public UUID extractOrganisationId(String token) {
        String orgId = extractClaim(token, claims -> claims.get("organisationId", String.class));
        if (orgId == null) {
            orgId = extractClaim(token, claims -> claims.get("tenantId", String.class));
        }
        return parseUuid(orgId);
    }

    public Date extractExpiration(String token) {
        return extractClaim(token, Claims::getExpiration);
    }

    public Date extractIssuedAt(String token) {
        return extractClaim(token, Claims::getIssuedAt);
    }

    public <T> T extractClaim(String token, Function<Claims, T> claimsResolver) {
        return claimsResolver.apply(extractAllClaims(token));
    }

    public String generateTokenWithFamily(User user, UUID currentGymId, String familyId) {
        Map<String, Object> claims = buildBaseClaims(user, TOKEN_TYPE_ACCESS);
        addAccessTokenClaims(claims, user, currentGymId);
        claims.put("familyId", familyId);
        return buildToken(claims, user.getEmail(), jwtExpiration);
    }

    public String generateRefreshTokenWithFamily(User user, String familyId) {
        Map<String, Object> claims = buildBaseClaims(user, TOKEN_TYPE_REFRESH);
        claims.put("familyId", familyId);
        return buildToken(claims, user.getEmail(), refreshExpiration);
    }

    // ==================== PRIVATE HELPERS ====================
    private Map<String, Object> buildBaseClaims(User user, String tokenType) {
        Map<String, Object> claims = new HashMap<>();
        claims.put(CLAIM_TOKEN_TYPE, tokenType);
        claims.put("userId", user.getId().toString());
        claims.put("email", user.getEmail());

        claims.put("organisationId", uuidToString(user.getOrganisationId()));
        claims.put("tenantId", uuidToString(user.getOrganisationId()));
        return claims;
    }

    private void addAccessTokenClaims(Map<String, Object> claims, User user, UUID gymId) {
        claims.put("email", user.getEmail());
        claims.put("gymId", uuidToString(gymId));
        claims.put("role", user.getRole().name());
        claims.put("emailVerified", user.isEmailVerified());
    }

    private String buildToken(Map<String, Object> claims, String subject, long expirationMs) {
        Date now = new Date();
        return Jwts.builder()
                .claims(claims)
                .subject(subject)
                .issuedAt(now)
                .expiration(new Date(now.getTime() + expirationMs))
                .signWith(getSigningKey(), Jwts.SIG.HS256)
                .compact();
    }

    private Claims extractAllClaims(String token) {
        return Jwts.parser()
                .verifyWith(getSigningKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    private boolean isTokenExpired(String token) {
        return extractExpiration(token).before(new Date());
    }

    private SecretKey getSigningKey() {
        byte[] keyBytes = Decoders.BASE64.decode(jwtSecret);
        return Keys.hmacShaKeyFor(keyBytes);
    }

    private String uuidToString(UUID uuid) {
        return uuid != null ? uuid.toString() : null;
    }

    private UUID parseUuid(String uuidString) {
        return uuidString != null ? UUID.fromString(uuidString) : null;
    }
}
