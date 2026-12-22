package com.gymmate.whitelabel.api.dto;

/**
 * A tenant's brand for messages it sends: each field is the gym's value when set, otherwise the
 * organisation's, and may be null. Colours are uppercase {@code #RRGGBB}. Holds no credentials.
 */
public record WhitelabelBrand(
        String brandName,
        String logoUrl,
        String primaryColor,
        String secondaryColor,
        String supportEmail,
        String supportPhone) {
}
