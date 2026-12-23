package com.gymmate.onboarding.internal.application.dto;

/**
 * The gym a join code leads to, shown to a member before they register so they can tell they
 * typed the right code. It holds only what the gym's public join page shows, never the
 * organisation's name, which defaults to the owner's first name.
 *
 * @param code    the join code as it is stored (lowercase, trimmed)
 * @param gymName the name members see: the gym's brand name when one is set, otherwise the gym's name
 * @param logoUrl the brand's logo, or null when none is set
 */
public record JoinCodeResponse(String code, String gymName, String logoUrl) {
}
