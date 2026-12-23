package com.gymmate.scheduling.internal.application;

import com.gymmate.identity.api.IdentityApi;
import com.gymmate.identity.api.dto.MemberName;
import com.gymmate.organisation.api.OrganisationApi;
import com.gymmate.organisation.api.dto.GymSummary;
import com.gymmate.scheduling.internal.application.dto.BookingResponse;
import com.gymmate.scheduling.internal.application.dto.MemberBookingResponse;
import com.gymmate.scheduling.internal.application.dto.MyReviewResponse;
import com.gymmate.scheduling.internal.application.dto.RatingsResponse;
import com.gymmate.scheduling.internal.application.dto.ReviewCommentPage;
import com.gymmate.scheduling.internal.application.dto.ReviewRequest;
import com.gymmate.scheduling.internal.application.dto.StaffReviewPage;
import com.gymmate.scheduling.internal.application.port.ClassBookingRepository;
import com.gymmate.scheduling.internal.application.port.ClassReviewRepository;
import com.gymmate.scheduling.internal.application.port.ClassScheduleRepository;
import com.gymmate.scheduling.internal.domain.ClassBooking;
import com.gymmate.scheduling.internal.domain.ClassReview;
import com.gymmate.scheduling.internal.domain.ClassSchedule;
import com.gymmate.scheduling.internal.domain.ReviewComment;
import com.gymmate.scheduling.internal.domain.ReviewedClass;
import com.gymmate.shared.constants.BookingStatus;
import com.gymmate.shared.exception.DomainException;
import com.gymmate.shared.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Members' ratings and reviews of the classes they attended. */
@Service
@RequiredArgsConstructor
@Transactional
public class ClassReviewService {

  private static final int PAGE_SIZE = 20;

  private final ClassReviewRepository reviewRepository;
  private final ClassBookingRepository bookingRepository;
  private final ClassScheduleRepository scheduleRepository;
  private final OrganisationApi organisationApi;
  private final IdentityApi identityApi;

  /** Writes the member's review of a booking, or replaces it, so a retried request is safe. */
  public MyReviewResponse review(UUID bookingId, UUID memberId, ReviewRequest request) {
    ClassBooking booking = bookingRepository.findById(bookingId)
        .filter(b -> b.getMemberId().equals(memberId))
        .orElseThrow(() -> new ResourceNotFoundException("ClassBooking", bookingId.toString()));
    ClassSchedule session = scheduleRepository.findById(booking.getClassScheduleId())
        .orElseThrow(() -> new ResourceNotFoundException("ClassSchedule", booking.getClassScheduleId().toString()));
    GymSummary gym = requireGym(session.getGymId());
    if (!canReview(booking, session, GymTime.latestNow(Optional.of(gym)))) {
      throw new DomainException("NOT_ATTENDED", "You can review a class once you've attended it");
    }

    ClassReview review = reviewRepository.findByBookingId(bookingId).orElseGet(() -> {
      ClassReview created = ClassReview.builder().bookingId(bookingId).memberId(memberId).build();
      created.setOrganisationId(gym.organisationId());
      created.setGymId(gym.id());
      return created;
    });
    if (review.getTrainerId() == null) review.setTrainerId(session.getTrainerId());
    review.rate(request.gymRating(), request.gymComment(), request.trainerRating(), request.trainerComment());
    return MyReviewResponse.from(reviewRepository.save(review));
  }

  /** The member's bookings, each with their review of it and whether they can write one. */
  @Transactional(readOnly = true)
  public List<MemberBookingResponse> withReviews(UUID memberId, List<ClassBooking> bookings) {
    // Only these could have been attended, so nothing is read for the rest.
    List<UUID> attended = bookings.stream().filter(ClassReviewService::attended).map(ClassBooking::getClassScheduleId).distinct().toList();
    Map<UUID, ClassSchedule> sessions = attended.isEmpty() ? Map.of() : scheduleRepository.findByIds(attended).stream()
        .collect(Collectors.toMap(ClassSchedule::getId, Function.identity()));
    Map<UUID, ClassReview> reviews = attended.isEmpty() ? Map.of() : reviewRepository.findByMemberId(memberId).stream()
        .collect(Collectors.toMap(ClassReview::getBookingId, Function.identity()));
    Map<UUID, LocalDateTime> now = new HashMap<>();
    return bookings.stream().map(b -> {
      ClassSchedule session = sessions.get(b.getClassScheduleId());
      ClassReview review = reviews.get(b.getId());
      boolean canReview = session != null && canReview(b, session,
          now.computeIfAbsent(session.getGymId(), id -> GymTime.latestNow(organisationApi.findGym(id))));
      return new MemberBookingResponse(BookingResponse.from(b), canReview, review == null ? null : MyReviewResponse.from(review));
    }).toList();
  }

  @Transactional(readOnly = true)
  public RatingsResponse ratings(UUID gymId) {
    GymSummary gym = requireGym(gymId);
    return new RatingsResponse(reviewRepository.summariseGym(gymId),
        reviewRepository.summariseTrainers(gym.organisationId()).entrySet().stream()
            .map(e -> new RatingsResponse.TrainerRating(e.getKey(), e.getValue().average(), e.getValue().count()))
            .toList());
  }

  @Transactional(readOnly = true)
  public ReviewCommentPage gymComments(UUID gymId, int page) {
    requireGym(gymId);
    return commentPage(reviewRepository.findGymComments(gymId, PAGE_SIZE + 1, offset(page)));
  }

  @Transactional(readOnly = true)
  public ReviewCommentPage trainerComments(UUID trainerId, int page) {
    if (identityApi.findTrainer(trainerId).isEmpty()) {
      throw new ResourceNotFoundException("Trainer", trainerId.toString());
    }
    return commentPage(reviewRepository.findTrainerComments(trainerId, PAGE_SIZE + 1, offset(page)));
  }

  @Transactional(readOnly = true)
  public StaffReviewPage forStaff(UUID gymId, int page) {
    requireGym(gymId);
    List<ReviewedClass> found = reviewRepository.findByGymId(gymId, PAGE_SIZE + 1, offset(page));
    List<ReviewedClass> shown = found.stream().limit(PAGE_SIZE).toList();
    Map<UUID, MemberName> names = names(shown.stream().map(r -> r.review().getMemberId()).toList());
    return new StaffReviewPage(shown.stream().map(r -> {
      ClassReview review = r.review();
      MemberName name = names.get(review.getMemberId());
      return new StaffReviewPage.Item(review.getId(), review.getMemberId(), name == null ? null : name.fullName(),
          r.className(), r.startTime(), review.getTrainerId(), review.getGymRating(), review.getGymComment(),
          review.getTrainerRating(), review.getTrainerComment(), review.isCommentsHidden(), review.getCreatedAt());
    }).toList(), found.size() > PAGE_SIZE);
  }

  /** Hides a review's comments from members, or shows them again. Its stars count either way. */
  public void setCommentsHidden(UUID reviewId, boolean hidden) {
    ClassReview review = reviewRepository.findById(reviewId)
        .orElseThrow(() -> new ResourceNotFoundException("ClassReview", reviewId.toString()));
    review.setCommentsHidden(hidden);
    reviewRepository.save(review);
  }

  private static boolean attended(ClassBooking booking) {
    return booking.isCheckedIn() && booking.getStatus() != BookingStatus.CANCELLED && booking.getStatus() != BookingStatus.NO_SHOW;
  }

  private static boolean canReview(ClassBooking booking, ClassSchedule session, LocalDateTime now) {
    return attended(booking) && (booking.getStatus() == BookingStatus.COMPLETED || !session.getEndTime().isAfter(now));
  }

  private ReviewCommentPage commentPage(List<ReviewComment> found) {
    List<ReviewComment> shown = found.stream().limit(PAGE_SIZE).toList();
    Map<UUID, MemberName> names = names(shown.stream().map(ReviewComment::memberId).toList());
    return new ReviewCommentPage(shown.stream().map(c -> {
      MemberName name = names.get(c.memberId());
      return new ReviewCommentPage.Item(c.id(), name == null ? null : name.firstName(), c.rating(), c.comment(), c.createdAt());
    }).toList(), found.size() > PAGE_SIZE);
  }

  private Map<UUID, MemberName> names(Collection<UUID> memberIds) {
    if (memberIds.isEmpty()) return Map.of();
    return identityApi.findMemberNames(memberIds).stream().collect(Collectors.toMap(MemberName::memberId, Function.identity()));
  }

  private static long offset(int page) {
    return (long) Math.max(page, 0) * PAGE_SIZE;
  }

  /** Another organisation's gym counts as not found. */
  private GymSummary requireGym(UUID gymId) {
    return organisationApi.findGym(gymId)
        .orElseThrow(() -> new ResourceNotFoundException("Gym", gymId.toString()));
  }
}
