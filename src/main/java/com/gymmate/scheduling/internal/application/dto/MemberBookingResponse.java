package com.gymmate.scheduling.internal.application.dto;

import com.fasterxml.jackson.annotation.JsonUnwrapped;

/**
 * A booking in the member's own list.
 *
 * @param canReview they attended it and it is over
 * @param review    their review of it; null when they haven't written one
 */
public record MemberBookingResponse(
    @JsonUnwrapped BookingResponse booking,
    boolean canReview,
    MyReviewResponse review
) {
}
