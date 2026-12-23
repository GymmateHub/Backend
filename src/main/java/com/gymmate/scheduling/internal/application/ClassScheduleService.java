package com.gymmate.scheduling.internal.application;

import com.gymmate.scheduling.internal.domain.ClassSchedule;
import com.gymmate.shared.constants.ClassScheduleStatus;
import com.gymmate.scheduling.internal.application.port.ClassScheduleRepository;
import com.gymmate.identity.api.IdentityApi;
import com.gymmate.identity.api.dto.TrainerSummary;
import com.gymmate.organisation.api.OrganisationApi;
import com.gymmate.shared.exception.ConflictException;
import com.gymmate.shared.exception.DomainException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional
public class ClassScheduleService {
  private final ClassScheduleRepository scheduleRepository;
  private final IdentityApi identityApi;
  private final OrganisationApi organisationApi;

  /** A trainer can hand a session back until this long before it starts; then only a manager can change it. */
  static final Duration HAND_BACK_NOTICE = Duration.ofHours(24);

  public ClassSchedule createSchedule(ClassSchedule schedule) {
    if (schedule.getClassId() == null) throw new DomainException("MISSING_CLASS", "Class id is required");
    // check trainer/area conflicts
    if (schedule.getTrainerId() != null) {
      requireAssignable(schedule.getTrainerId());
      requireNoClash(null, schedule.getTrainerId(), schedule.getStartTime(), schedule.getEndTime());
    }
    if (schedule.getAreaId() != null && scheduleRepository.hasAreaConflict(schedule.getAreaId(), schedule.getStartTime(), schedule.getEndTime())) {
      throw new DomainException("AREA_CONFLICT", "Area is occupied in this time range");
    }
    return scheduleRepository.save(schedule);
  }

  public ClassSchedule getSchedule(UUID id) {
    return scheduleRepository.findById(id).orElseThrow(() -> new DomainException("NOT_FOUND", "Class schedule not found"));
  }

  public List<ClassSchedule> listByGym(UUID gymId) {
    // Another organisation's gym counts as having none.
    return organisationApi.findGym(gymId).isPresent() ? scheduleRepository.findByGymId(gymId) : List.of();
  }

  public List<ClassSchedule> listByClass(UUID classId) {
    return scheduleRepository.findByClassId(classId);
  }

  public ClassSchedule updateSchedule(ClassSchedule schedule) {
    ClassSchedule existing = getSchedule(schedule.getId());
    // only allow updates if not in progress/completed
    if (existing.getStatus() != ClassScheduleStatus.SCHEDULED) {
      throw new DomainException("INVALID_STATE", "Only scheduled classes can be updated");
    }
    UUID trainerId = schedule.getTrainerId();
    boolean newTrainer = !Objects.equals(trainerId, existing.getTrainerId());
    boolean moved = !Objects.equals(schedule.getStartTime(), existing.getStartTime())
        || !Objects.equals(schedule.getEndTime(), existing.getEndTime());
    if (trainerId != null && newTrainer) {
      requireAssignable(trainerId);
    }
    if (trainerId != null && (newTrainer || moved)) {
      requireNoClash(existing.getId(), trainerId, schedule.getStartTime(), schedule.getEndTime());
    }
    existing.setStartTime(schedule.getStartTime());
    existing.setEndTime(schedule.getEndTime());
    existing.setCapacityOverride(schedule.getCapacityOverride());
    existing.setPriceOverride(schedule.getPriceOverride());
    existing.setTrainerId(schedule.getTrainerId());
    existing.setAreaId(schedule.getAreaId());
    return scheduleRepository.save(existing);
  }

  /** The sessions the signed-in trainer teaches, at any of the organisation's gyms, oldest first. */
  @Transactional(readOnly = true)
  public List<ClassSchedule> listTaughtBy(UUID userId, LocalDateTime from) {
    return scheduleRepository.findByTrainerIdStartingFrom(requireOwnTrainer(userId).id(), from);
  }

  /** A trainer takes a session nobody teaches yet. The first to ask gets it; asking again changes nothing. */
  public void claim(UUID id, UUID userId) {
    TrainerSummary trainer = requireOwnTrainer(userId);
    ClassSchedule session = getSchedule(id);
    if (trainer.id().equals(session.getTrainerId())) {
      return;
    }
    if (!session.isScheduled()) {
      throw new DomainException("SCHEDULE_NOT_AVAILABLE", "This session is no longer scheduled");
    }
    if (!session.getStartTime().isAfter(gymNow(session))) {
      throw new DomainException("SCHEDULE_STARTED", "This class has already started");
    }
    requireNoClash(id, trainer.id(), session.getStartTime(), session.getEndTime());
    if (!scheduleRepository.assignTrainerIfFree(id, trainer.id())) {
      throw new ConflictException("Another trainer already has this class");
    }
  }

  /** The trainer gives the session up, so another can take it. */
  public void handBack(UUID id, UUID userId) {
    TrainerSummary trainer = requireOwnTrainer(userId);
    ClassSchedule session = getSchedule(id);
    if (!trainer.id().equals(session.getTrainerId())) {
      throw new DomainException("NOT_YOUR_CLASS", "This class isn't yours to hand back");
    }
    if (session.getStartTime().isBefore(gymNow(session).plus(HAND_BACK_NOTICE))) {
      throw new DomainException("TOO_LATE_TO_HAND_BACK",
          "It's less than 24 hours to this class. Ask a manager to find someone else");
    }
    scheduleRepository.removeTrainer(id, trainer.id());
  }

  private LocalDateTime gymNow(ClassSchedule session) {
    return GymTime.earliestNow(organisationApi.findGym(session.getGymId()));
  }

  private TrainerSummary requireOwnTrainer(UUID userId) {
    return identityApi.findTrainerByUserId(userId)
        .filter(TrainerSummary::active)
        .orElseThrow(() -> new DomainException("NO_TRAINER_PROFILE",
            "Your account has no active trainer profile. Ask the gym owner to set it up"));
  }

  private void requireAssignable(UUID trainerId) {
    if (identityApi.findTrainer(trainerId).filter(TrainerSummary::active).isEmpty()) {
      throw new DomainException("INVALID_TRAINER", "Trainer must be one of the organisation's active trainers");
    }
  }

  /** @param sessionId the session being given to the trainer, which can't clash with itself; null when new */
  private void requireNoClash(UUID sessionId, UUID trainerId, LocalDateTime start, LocalDateTime end) {
    if (scheduleRepository.lockTrainerAndFindOverlaps(trainerId, start, end).stream().anyMatch(id -> !id.equals(sessionId))) {
      throw new DomainException("TRAINER_CONFLICT", "Trainer has another scheduled class in this time range");
    }
  }

  public void deleteSchedule(UUID id) {
    ClassSchedule existing = getSchedule(id);
    if (existing.getStatus() == ClassScheduleStatus.IN_PROGRESS) {
      throw new DomainException("INVALID_STATE", "Cannot delete an in-progress schedule");
    }
    scheduleRepository.delete(existing);
  }

  public List<ClassSchedule> findAvailable(UUID gymId, LocalDateTime start, LocalDateTime end) {
    return scheduleRepository.findAvailableSchedules(gymId, start, end);
  }
}
