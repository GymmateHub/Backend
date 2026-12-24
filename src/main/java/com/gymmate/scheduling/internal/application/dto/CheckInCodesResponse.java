package com.gymmate.scheduling.internal.application.dto;

import java.util.List;

/**
 * What a session's check-in screen shows, one code after another.
 *
 * @param codes           the current code first; ask again before the last one ends
 * @param secondsPerCode  how long each is shown
 * @param secondsLeft     how long the first one still has
 */
public record CheckInCodesResponse(List<String> codes, long secondsPerCode, long secondsLeft) {
}
