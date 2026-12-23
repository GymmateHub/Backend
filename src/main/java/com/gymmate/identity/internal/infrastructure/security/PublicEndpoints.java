package com.gymmate.identity.internal.infrastructure.security;

/**
 * Every URL that can be called without signing in, by HTTP method. This is the whole public
 * surface of the API; anything not listed here (including the API root) answers 401.
 *
 * <p>Plus, for every method: {@code /error} (so error responses can render) and
 * {@code /actuator/health} (container and uptime probes, status only).
 */
public final class PublicEndpoints {

    private PublicEndpoints() {
    }

    public static final String[] POST = {
            // sign in, sign up and account recovery
            "/api/auth/login",
            "/api/auth/refresh",
            "/api/auth/register/owner",
            "/api/auth/register/member",
            "/api/auth/register/verify-otp",
            "/api/auth/register/resend-otp",
            "/api/auth/invite/accept",
            "/api/auth/password-reset/request",
            "/api/auth/password-reset/confirm",
            // provider webhooks (each verifies its own signature)
            "/api/webhooks/stripe/platform",
            "/api/webhooks/stripe/connect",
            "/api/webhooks/ses/events",
            "/api/webhooks/ses/unsubscribe",
    };

    public static final String[] GET = {
            // the member app checks a gym's join code before registration
            "/api/auth/register/join-code",
            "/api/auth/invite/validate",
            // one-click unsubscribe link in emails
            "/api/webhooks/ses/unsubscribe",
            // public directory of the gyms that chose to be listed, and one gym's page
            "/api/directory/gyms",
            "/api/directory/gyms/*",
    };
}
