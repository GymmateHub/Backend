package com.gymmate.identity.internal.infrastructure.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Makes the API reference (Scalar page and OpenAPI spec) reachable by developers in any
 * environment, including production, behind HTTP Basic authentication.
 *
 * <p>A browser address bar cannot send a bearer token, so the docs paths get their own filter
 * chain that asks for a username and password through the browser's native prompt. The
 * credentials come from {@code app.docs.username} / {@code app.docs.password}
 * ({@code APP_DOCS_USERNAME} / {@code APP_DOCS_PASSWORD}). The chain exists only when a password is
 * set, so a deployment that does not configure one keeps the docs locked to platform admins.
 *
 * <p>The credentials unlock only {@code /scalar.html} and {@code /v3/api-docs}. They do not
 * authenticate any API call, which still needs a JWT.
 */
@Configuration
@ConditionalOnExpression("'${app.docs.password:}'.length() > 0")
public class DocsSecurityConfig {

    static final String[] DOCS_PATHS = {"/scalar.html", "/v3/api-docs", "/v3/api-docs/**"};

    @Bean
    @Order(1)
    public SecurityFilterChain docsSecurityFilterChain(
            HttpSecurity http,
            PasswordEncoder passwordEncoder,
            @Value("${app.docs.username:docs}") String username,
            @Value("${app.docs.password}") String password) throws Exception {

        var docsUser = User.withUsername(username)
                .password(passwordEncoder.encode(password))
                .authorities("docs:read")
                .build();
        var provider = new DaoAuthenticationProvider(new InMemoryUserDetailsManager(docsUser));
        provider.setPasswordEncoder(passwordEncoder);

        http
                .securityMatcher(DOCS_PATHS)
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authenticationProvider(provider)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, DOCS_PATHS).hasAuthority("docs:read")
                        .anyRequest().denyAll())
                .httpBasic(Customizer.withDefaults());
        return http.build();
    }
}
