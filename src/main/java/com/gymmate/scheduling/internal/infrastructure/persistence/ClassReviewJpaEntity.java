package com.gymmate.scheduling.internal.infrastructure.persistence;

import com.gymmate.scheduling.internal.domain.ClassReview;
import com.gymmate.shared.infrastructure.persistence.DomainModel;
import com.gymmate.shared.infrastructure.persistence.GymScopedJpaEntity;
import jakarta.persistence.*;
import lombok.*;

import java.util.UUID;

/**
 * Persistence model of {@link ClassReview} (state and mapping only; behaviour lives in the domain class).
 */
@Entity(name = "ClassReview")
@Table(name = "class_reviews")
@Getter
@Setter
@NoArgsConstructor
@DomainModel(ClassReview.class)
public class ClassReviewJpaEntity extends GymScopedJpaEntity {

    @Column(name = "booking_id", nullable = false, unique = true)
    private UUID bookingId;

    @Column(name = "member_id", nullable = false)
    private UUID memberId;

    @Column(name = "trainer_id")
    private UUID trainerId;

    @Column(name = "gym_rating", nullable = false)
    private Integer gymRating;

    @Column(name = "gym_comment", length = ClassReview.MAX_COMMENT)
    private String gymComment;

    @Column(name = "trainer_rating")
    private Integer trainerRating;

    @Column(name = "trainer_comment", length = ClassReview.MAX_COMMENT)
    private String trainerComment;

    @Column(name = "comments_hidden", nullable = false)
    private boolean commentsHidden;
}
