package com.gymmate.identity.internal.infrastructure.security;

import com.gymmate.identity.internal.application.JwtService;
import com.gymmate.identity.internal.application.RateLimitingService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("RateLimitingFilter")
class RateLimitingFilterTest {

    private final RateLimitingService rateLimitingService = mock(RateLimitingService.class);
    private final RateLimitingFilter filter =
            new RateLimitingFilter(rateLimitingService, JsonMapper.builder().build(), mock(JwtService.class));

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"/api/auth/login", "/api/auth/logi%6e", "/api/auth/logi%6E", "/api/%61uth/login"})
    @DisplayName("applies a route's own limit however its path is encoded")
    void encodedPathsShareTheLimit(String uri) throws Exception {
        when(rateLimitingService.isAllowed(anyString(), anyString(), anyString())).thenReturn(true);
        when(rateLimitingService.isAllowed(anyString(), eq("/api/auth/login"), anyString())).thenReturn(false);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(new MockHttpServletRequest("POST", uri), response, chain);

        assertThat(response.getStatus()).isEqualTo(429);
        assertThat(chain.getRequest()).as("request passed on").isNull();
    }
}
