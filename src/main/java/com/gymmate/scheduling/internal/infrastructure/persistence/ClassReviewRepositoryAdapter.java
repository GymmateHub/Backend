package com.gymmate.scheduling.internal.infrastructure.persistence;

import com.gymmate.scheduling.internal.application.port.ClassReviewRepository;
import com.gymmate.scheduling.internal.domain.ClassReview;
import com.gymmate.scheduling.internal.domain.RatingSummary;
import com.gymmate.scheduling.internal.domain.ReviewComment;
import com.gymmate.scheduling.internal.domain.ReviewedClass;
import com.gymmate.scheduling.internal.infrastructure.persistence.ClassReviewJpaRepository.ClassRow;
import com.gymmate.scheduling.internal.infrastructure.persistence.ClassReviewJpaRepository.CommentRow;
import com.gymmate.scheduling.internal.infrastructure.persistence.ClassReviewJpaRepository.SummaryRow;
import com.gymmate.shared.infrastructure.persistence.DomainPersistenceContexts;
import com.gymmate.shared.infrastructure.persistence.JpaDomainRepositoryAdapter;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Persistence adapter implementing {@link ClassReviewRepository} with Spring Data JPA; CRUD comes
 * from {@link JpaDomainRepositoryAdapter}, only the review finders live here.
 */
@Component
@Transactional
public class ClassReviewRepositoryAdapter extends JpaDomainRepositoryAdapter<ClassReview, UUID, ClassReviewJpaRepository>
        implements ClassReviewRepository {

    public ClassReviewRepositoryAdapter(ClassReviewJpaRepository jpaRepository, DomainPersistenceContexts contexts) {
        super(jpaRepository, contexts);
    }

    @Override
    public Optional<ClassReview> findByBookingId(UUID bookingId) {
        return this.<Optional<ClassReview>>fromJpa(jpaRepository.findByBookingId(bookingId));
    }

    @Override
    public List<ClassReview> findByMemberId(UUID memberId) {
        return this.<List<ClassReview>>fromJpa(jpaRepository.findByMemberId(memberId));
    }

    @Override
    public RatingSummary summariseGym(UUID gymId) {
        return jpaRepository.summariseGym(gymId).map(ClassReviewRepositoryAdapter::summary).orElse(RatingSummary.NONE);
    }

    @Override
    public Map<UUID, RatingSummary> summariseTrainers(UUID organisationId) {
        return jpaRepository.summariseTrainers(organisationId).stream()
                .collect(Collectors.toMap(SummaryRow::getId, ClassReviewRepositoryAdapter::summary));
    }

    @Override
    public List<ReviewComment> findGymComments(UUID gymId, int limit, long offset) {
        return jpaRepository.findGymComments(gymId, limit, offset).stream().map(ClassReviewRepositoryAdapter::comment).toList();
    }

    @Override
    public List<ReviewComment> findTrainerComments(UUID trainerId, int limit, long offset) {
        return jpaRepository.findTrainerComments(trainerId, limit, offset).stream().map(ClassReviewRepositoryAdapter::comment).toList();
    }

    @Override
    public List<ReviewedClass> findByGymId(UUID gymId, int limit, long offset) {
        List<ClassReview> reviews = this.<List<ClassReview>>fromJpa(jpaRepository.findByGymId(gymId, limit, offset));
        if (reviews.isEmpty()) return List.of();
        Map<UUID, ClassRow> classes = jpaRepository.findClasses(reviews.stream().map(ClassReview::getBookingId).toList()).stream()
                .collect(Collectors.toMap(ClassRow::getBookingId, Function.identity()));
        return reviews.stream().map(r -> {
            ClassRow c = classes.get(r.getBookingId());
            return new ReviewedClass(r, c == null ? null : c.getClassName(), c == null ? null : c.getStartTime());
        }).toList();
    }

    private static RatingSummary summary(SummaryRow row) {
        return new RatingSummary(row.getAverage(), row.getRatings());
    }

    private static ReviewComment comment(CommentRow row) {
        return new ReviewComment(row.getId(), row.getMemberId(), row.getRating(), row.getComment(), row.getCreatedAt());
    }
}
