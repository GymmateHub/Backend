package com.gymmate.identity.internal.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("Rate limits while Redis is down")
class RateLimitingServiceTest {

    private static final String RESET = "/api/auth/password-reset/request";

    @Test
    @DisplayName("still apply, per address, without waiting for Redis on every request")
    void limitsStillApply() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any(), any(), any()))
                .thenThrow(new RedisConnectionFailureException("down"));
        RateLimitingService service = new RateLimitingService(redis);

        for (int i = 0; i < 10; i++) {
            assertThat(service.isAllowed("203.0.113.7", RESET, "203.0.113.7")).isTrue();
        }
        assertThat(service.isAllowed("203.0.113.7", RESET, "203.0.113.7")).isFalse();
        assertThat(service.isAllowed("203.0.113.8", RESET, "203.0.113.8")).isTrue();
        verify(redis, times(1)).execute(any(RedisScript.class), anyList(), any(), any(), any());
    }

    @Test
    @DisplayName("start again when the window ends")
    void windowsEnd() {
        LocalRateLimiter limiter = new LocalRateLimiter();
        assertThat(limiter.isAllowed("a", 1, Duration.ofSeconds(1), 0)).isTrue();
        assertThat(limiter.isAllowed("a", 1, Duration.ofSeconds(1), 999)).isFalse();
        assertThat(limiter.isAllowed("a", 1, Duration.ofSeconds(1), 1000)).isTrue();
    }

    @Test
    @DisplayName("take bounded memory however many addresses call")
    void memoryIsBounded() {
        LocalRateLimiter limiter = new LocalRateLimiter();
        for (int i = 0; i < LocalRateLimiter.MAX_KEYS * 2; i++) {
            limiter.isAllowed("ip" + i, 5, Duration.ofHours(1), 0);
        }
        assertThat(limiter.size()).isLessThanOrEqualTo(LocalRateLimiter.MAX_KEYS);
    }

    @Test
    @DisplayName("count every page of the public directory together, apart from searches")
    void directoryPagesShareALimit() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any(), any(), any()))
                .thenThrow(new RedisConnectionFailureException("down"));
        RateLimitingService service = new RateLimitingService(redis);

        for (int i = 0; i < 120; i++) {
            assertThat(service.isAllowed("203.0.113.7", "/api/directory/gyms/gym-" + i, "203.0.113.7")).isTrue();
        }
        assertThat(service.isAllowed("203.0.113.7", "/api/directory/gyms/one-more", "203.0.113.7")).isFalse();
        for (int i = 0; i < 60; i++) {
            assertThat(service.isAllowed("203.0.113.7", "/api/directory/gyms", "203.0.113.7")).isTrue();
        }
        assertThat(service.isAllowed("203.0.113.7", "/api/directory/gyms", "203.0.113.7")).isFalse();
    }
}
