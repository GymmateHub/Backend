package com.gymmate.scheduling.internal.domain;

import java.time.LocalDateTime;

/** A review with the class it is about. */
public record ReviewedClass(ClassReview review, String className, LocalDateTime startTime) {
}
