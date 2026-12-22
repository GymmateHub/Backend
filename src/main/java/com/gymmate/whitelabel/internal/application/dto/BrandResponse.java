package com.gymmate.whitelabel.internal.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The caller's brand, safe for any signed-in user: names, logo, colours and support contacts
 * only. Each field is the gym's value when set, otherwise the organisation's; every field may be
 * null. Colours are uppercase {@code #RRGGBB}.
 *
 * <p>Holds no delivery settings or credentials (SMTP, WhatsApp, newsletter). Keep it that way:
 * members read this.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record BrandResponse(
        String brandName,
        String logoUrl,
        String primaryColor,
        String secondaryColor,
        String supportEmail,
        String supportPhone) {

    /** Nothing configured: the client falls back to GymMate's defaults. */
    public static BrandResponse empty() {
        return new BrandResponse(null, null, null, null, null, null);
    }
}
