package com.gymmate.identity.api.dto;

import java.util.UUID;

public record MemberName(UUID memberId, String firstName, String lastName) {

    public String fullName() {
        return ((firstName == null ? "" : firstName) + " " + (lastName == null ? "" : lastName)).trim();
    }
}
