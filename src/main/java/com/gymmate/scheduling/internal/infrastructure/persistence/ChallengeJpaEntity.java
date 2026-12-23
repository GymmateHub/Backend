package com.gymmate.scheduling.internal.infrastructure.persistence;

import com.gymmate.scheduling.internal.domain.Challenge;
import com.gymmate.shared.infrastructure.persistence.DomainModel;
import com.gymmate.shared.infrastructure.persistence.GymScopedJpaEntity;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDate;

/**
 * Persistence model of {@link Challenge} (state and mapping only; behaviour lives in the domain class).
 */
@Entity(name = "Challenge")
@Table(name = "challenges")
@Getter
@Setter
@NoArgsConstructor
@DomainModel(Challenge.class)
public class ChallengeJpaEntity extends GymScopedJpaEntity {

    @Column(nullable = false, length = 150)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(length = 50)
    private String category;

    @Column(name = "target_classes", nullable = false)
    private Integer targetClasses;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false)
    private LocalDate endDate;

    @Column(nullable = false)
    private Integer points = 0;
}
