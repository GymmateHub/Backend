package com.gymmate.identity.internal.application;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Collections;
import java.util.Map;

@Service
@Slf4j
@RequiredArgsConstructor
public class RateLimitingService {

  /** How long to count in memory after Redis fails, so requests don't each wait for it to time out. */
  private static final Duration REDIS_RETRY = Duration.ofSeconds(10);

  private final StringRedisTemplate stringRedisTemplate;
  private final LocalRateLimiter localLimiter = new LocalRateLimiter();
  private volatile long redisRetryAt = 0;

  private static final String RATE_LIMIT_PREFIX = "rate_limit:";
  private static final String IP_RATE_LIMIT_PREFIX = "ip_rate_limit:";

  private static final String DIRECTORY_PAGES = "/api/directory/gyms/";

  // Rate limit configurations (aligned with actual controller routes)
  private static final Map<String, RateLimitConfig> RATE_LIMITS = Map.ofEntries(
    Map.entry("/api/auth/login", new RateLimitConfig(20, Duration.ofMinutes(15))),
    Map.entry("/api/auth/register/owner", new RateLimitConfig(10, Duration.ofMinutes(60))),
    Map.entry("/api/auth/register/member", new RateLimitConfig(15, Duration.ofMinutes(60))),
    // Join code lookups (the code is a query parameter so every code shares this bucket):
    // a few tries per member, with room for a class of new members on the gym's Wi-Fi.
    Map.entry("/api/auth/register/join-code", new RateLimitConfig(30, Duration.ofMinutes(15))),
    // The public directory. Every gym's page shares one bucket, so reading them all is slow.
    Map.entry("/api/directory/gyms", new RateLimitConfig(60, Duration.ofMinutes(5))),
    Map.entry(DIRECTORY_PAGES, new RateLimitConfig(120, Duration.ofMinutes(5))),
    Map.entry("/api/users/register/gym-owner", new RateLimitConfig(10, Duration.ofMinutes(60))),
    Map.entry("/api/auth/password-reset/request", new RateLimitConfig(10, Duration.ofMinutes(60))),
    Map.entry("/api/auth/password-reset/confirm", new RateLimitConfig(15, Duration.ofMinutes(15))),
    Map.entry("/api/auth/register/verify-otp", new RateLimitConfig(15, Duration.ofMinutes(5))),
    Map.entry("/api/auth/register/resend-otp", new RateLimitConfig(10, Duration.ofMinutes(5))),
    Map.entry("/api/auth/invite/validate", new RateLimitConfig(30, Duration.ofMinutes(15))),
    Map.entry("/api/auth/invite/accept", new RateLimitConfig(15, Duration.ofMinutes(15))),
    Map.entry("/api/ai/trainer/generate-plan", new RateLimitConfig(10, Duration.ofMinutes(60))),
    Map.entry("/api/admin/email-suppressions/lookup", new RateLimitConfig(60, Duration.ofMinutes(15))),
    Map.entry("/api/admin/email-suppressions/unblock", new RateLimitConfig(20, Duration.ofMinutes(15))),
    Map.entry("default", new RateLimitConfig(300, Duration.ofMinutes(1))),
    Map.entry("upload", new RateLimitConfig(50, Duration.ofMinutes(5)))
  );

  public boolean isAllowed(String identifier, String endpoint, String clientIp) {
    RateLimitConfig config = getRateLimitConfig(endpoint);
    String safeIdentifier = (identifier != null && !identifier.isBlank()) ? identifier : clientIp;
    String routeScope = resolveRouteBucket(endpoint);

    // Allow shared NAT headroom on unauthenticated /api/auth/login and default API traffic
    // (per-user limits and per-account lockout still protect individual accounts).
    boolean hasDistinctIdentifier = !safeIdentifier.equals(clientIp);
    RateLimitConfig ipConfig = ("/api/auth/login".equals(endpoint) || "default".equals(routeScope))
      ? new RateLimitConfig(config.limit() * 5, config.window())
      : config;

    boolean userAllowed = !hasDistinctIdentifier
      || checkRateLimit(RATE_LIMIT_PREFIX + routeScope + ":" + safeIdentifier, config);
    boolean ipAllowed = checkRateLimit(IP_RATE_LIMIT_PREFIX + routeScope + ":" + clientIp, ipConfig);

    return userAllowed && ipAllowed;
  }

  /** Counts in Redis or, while it is unavailable, in this instance's memory: limits never switch off. */
  private boolean checkRateLimit(String key, RateLimitConfig config) {
    if (redisIsDown()) {
      return localLimiter.isAllowed(key, config.limit(), config.window(), System.currentTimeMillis());
    }
    try {
      String luaScript = """
                local key = KEYS[1]
                local limit = tonumber(ARGV[1])
                local window = tonumber(ARGV[2])
                local current_time = tonumber(ARGV[3])

                local bucket_key = key .. ':' .. math.floor(current_time / window)
                local current = redis.call('GET', bucket_key)

                if current == false then
                    redis.call('SET', bucket_key, 1)
                    redis.call('EXPIRE', bucket_key, window)
                    return 1
                end

                if tonumber(current) < limit then
                    redis.call('INCR', bucket_key)
                    return 1
                end

                return 0
                """;

      DefaultRedisScript<Long> script = new DefaultRedisScript<>(luaScript, Long.class);
      Long result = stringRedisTemplate.execute(script,
        Collections.singletonList(key),
        String.valueOf(config.limit()),
        String.valueOf(config.window().toSeconds()),
        String.valueOf(System.currentTimeMillis() / 1000));

      return result != null && result == 1;
    } catch (Exception e) {
      redisRetryAt = System.currentTimeMillis() + REDIS_RETRY.toMillis();
      log.error("Rate limits can't reach Redis; counting in memory for {}s", REDIS_RETRY.toSeconds(), e);
      return localLimiter.isAllowed(key, config.limit(), config.window(), System.currentTimeMillis());
    }
  }

  private boolean redisIsDown() {
    return System.currentTimeMillis() < redisRetryAt;
  }

  private RateLimitConfig getRateLimitConfig(String endpoint) {
    return RATE_LIMITS.get(resolveRouteBucket(endpoint));
  }

  public int getLimitForEndpoint(String endpoint) {
    return getRateLimitConfig(endpoint).limit();
  }

  public long getRemainingRequests(String identifier, String endpoint, String clientIp) {
    RateLimitConfig config = getRateLimitConfig(endpoint);
    String safeIdentifier = (identifier != null && !identifier.isBlank()) ? identifier : clientIp;
    String routeScope = resolveRouteBucket(endpoint);
    long bucket = (System.currentTimeMillis() / 1000) / Math.max(1L, config.window().toSeconds());
    if (redisIsDown()) return config.limit();
    String bucketKey = RATE_LIMIT_PREFIX + routeScope + ":" + safeIdentifier + ":" + bucket;

    try {
      String current = stringRedisTemplate.opsForValue().get(bucketKey);
      if (current == null) return config.limit();
      return Math.max(0, config.limit() - Long.parseLong(current));
    } catch (Exception e) {
      log.debug("Failed to get remaining requests for key: {}", bucketKey, e);
      return config.limit();
    }
  }

  private String resolveRouteBucket(String endpoint) {
    if (RATE_LIMITS.containsKey(endpoint)) {
      return endpoint;
    }
    if (endpoint.startsWith(DIRECTORY_PAGES)) {
      return DIRECTORY_PAGES;
    }
    if (endpoint.contains("/upload")) {
      return "upload";
    }
    return "default";
  }

  public record RateLimitConfig(int limit, Duration window) {}
}
