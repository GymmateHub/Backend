package com.gymmate.scheduling.internal.application.port;

import com.gymmate.scheduling.internal.domain.ClassReview;
import com.gymmate.scheduling.internal.domain.RatingSummary;
import com.gymmate.scheduling.internal.domain.ReviewComment;
import com.gymmate.scheduling.internal.domain.ReviewedClass;
import com.gymmate.shared.application.port.DomainRepository;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** The finders look past the caller's current gym: check the gym, trainer or member first. */
public interface ClassReviewRepository extends DomainRepository<ClassReview, UUID> {

  Optional<ClassReview> findByBookingId(UUID bookingId);

  List<ClassReview> findByMemberId(UUID memberId);

  RatingSummary summariseGym(UUID gymId);

  /** Every rated trainer of the organisation, over all its gyms. */
  Map<UUID, RatingSummary> summariseTrainers(UUID organisationId);

  /** Comments on the gym that aren't hidden, newest first. */
  List<ReviewComment> findGymComments(UUID gymId, int limit, long offset);

  /** Comments on the trainer that aren't hidden, newest first. */
  List<ReviewComment> findTrainerComments(UUID trainerId, int limit, long offset);

  /** The gym's reviews, hidden ones and those without words included, newest first. */
  List<ReviewedClass> findByGymId(UUID gymId, int limit, long offset);
}
