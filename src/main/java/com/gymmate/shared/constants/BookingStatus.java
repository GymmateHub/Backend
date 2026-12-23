package com.gymmate.shared.constants;

public enum BookingStatus {
    CONFIRMED,
    CANCELLED,
    COMPLETED,
    NO_SHOW,
    /** Never given any more: a full session refuses bookings. Kept so old rows can still be read. */
    WAITLISTED
}

