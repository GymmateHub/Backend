package com.gymmate.organisation.internal.application.dto;

import jakarta.validation.constraints.NotNull;

/** Whether the organisation's gyms appear in the member app's public directory. */
public record DirectoryListingRequest(@NotNull(message = "listed is required") Boolean listed) {
}
