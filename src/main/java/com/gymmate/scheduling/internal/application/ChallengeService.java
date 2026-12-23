package com.gymmate.scheduling.internal.application;

import com.gymmate.organisation.api.OrganisationApi;
import com.gymmate.organisation.api.dto.GymSummary;
import com.gymmate.scheduling.internal.application.dto.ChallengeProgressResponse;
import com.gymmate.scheduling.internal.application.dto.ChallengeRequest;
import com.gymmate.scheduling.internal.application.dto.ChallengeResponse;
import com.gymmate.scheduling.internal.application.port.ChallengeRepository;
import com.gymmate.scheduling.internal.domain.Challenge;
import com.gymmate.scheduling.internal.domain.ChallengeProgress;
import com.gymmate.scheduling.internal.domain.ChallengeStatus;
import com.gymmate.shared.exception.DomainException;
import com.gymmate.shared.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Challenges a gym sets and its members join. Progress is counted from check-ins on every read,
 * so a late check-in or an edited target needs no correction. Every class attended within the
 * dates counts, including those before the member joined.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class ChallengeService {

  private final ChallengeRepository challengeRepository;
  private final OrganisationApi organisationApi;

  public ChallengeResponse create(UUID gymId, ChallengeRequest request) {
    GymSummary gym = requireGym(gymId);
    Challenge challenge = Challenge.builder().build();
    challenge.setOrganisationId(gym.organisationId());
    challenge.setGymId(gymId);
    apply(request, challenge);
    if (status(challenge, Optional.of(gym)) == ChallengeStatus.ENDED) {
      throw new DomainException("CHALLENGE_ENDED", "End date can't be in the past");
    }
    return ChallengeResponse.from(challengeRepository.save(challenge), status(challenge, Optional.of(gym)), 0, null);
  }

  public ChallengeResponse update(UUID id, ChallengeRequest request) {
    Challenge challenge = find(id);
    apply(request, challenge);
    return describe(challengeRepository.save(challenge), null);
  }

  /** Removes the challenge for everyone who joined it. Their bookings and check-ins stay. */
  public void delete(UUID id) {
    challengeRepository.delete(find(id));
  }

  /** @param memberId whose progress to include; null for staff */
  @Transactional(readOnly = true)
  public List<ChallengeResponse> listByGym(UUID gymId, UUID memberId) {
    requireGym(gymId);
    return describe(challengeRepository.findByGymId(gymId), progressOf(memberId));
  }

  /** The challenges the member joined at any of the organisation's gyms, latest start first. */
  @Transactional(readOnly = true)
  public List<ChallengeResponse> listJoined(UUID memberId) {
    return describe(challengeRepository.findByParticipant(memberId), progressOf(memberId));
  }

  @Transactional(readOnly = true)
  public ChallengeResponse get(UUID id, UUID memberId) {
    return describe(find(id), memberId);
  }

  @Transactional(readOnly = true)
  public List<ChallengeProgressResponse> participants(UUID id) {
    Challenge challenge = find(id);
    return challengeRepository.findProgressByChallenge(id).stream()
        .map(p -> ChallengeProgressResponse.from(challenge, p))
        .toList();
  }

  /** Joining twice is the same as joining once, so a retried request is safe. */
  public ChallengeResponse join(UUID id, UUID memberId) {
    Challenge challenge = find(id);
    if (status(challenge, organisationApi.findGym(challenge.getGymId())) == ChallengeStatus.ENDED) {
      throw new DomainException("CHALLENGE_ENDED", "This challenge has ended");
    }
    challengeRepository.addParticipant(id, memberId);
    return describe(challenge, memberId);
  }

  public ChallengeResponse leave(UUID id, UUID memberId) {
    Challenge challenge = find(id);
    challengeRepository.removeParticipant(id, memberId);
    return describe(challenge, memberId);
  }

  /** Another organisation's gym counts as not found. */
  private GymSummary requireGym(UUID gymId) {
    return organisationApi.findGym(gymId)
        .orElseThrow(() -> new ResourceNotFoundException("Gym", gymId.toString()));
  }

  private Challenge find(UUID id) {
    return challengeRepository.findById(id)
        .orElseThrow(() -> new ResourceNotFoundException("Challenge", id.toString()));
  }

  private static void apply(ChallengeRequest r, Challenge challenge) {
    challenge.updateDetails(r.title().trim(), r.description(), r.category(), r.targetClasses(),
        r.startDate(), r.endDate(), r.points() == null ? 0 : r.points());
  }

  private Map<UUID, ChallengeProgress> progressOf(UUID memberId) {
    if (memberId == null) return Map.of();
    return challengeRepository.findProgressByMember(memberId).stream()
        .collect(Collectors.toMap(ChallengeProgress::challengeId, Function.identity()));
  }

  private ChallengeResponse describe(Challenge challenge, UUID memberId) {
    return describe(List.of(challenge), progressOf(memberId)).getFirst();
  }

  private List<ChallengeResponse> describe(List<Challenge> challenges, Map<UUID, ChallengeProgress> mine) {
    Map<UUID, Long> participants = challengeRepository.countParticipants(challenges.stream().map(Challenge::getId).toList());
    Map<UUID, Optional<GymSummary>> gyms = new HashMap<>();
    return challenges.stream()
        .map(c -> ChallengeResponse.from(c, status(c, gyms.computeIfAbsent(c.getGymId(), organisationApi::findGym)),
            participants.getOrDefault(c.getId(), 0L), mine.get(c.getId())))
        .toList();
  }

  private static ChallengeStatus status(Challenge challenge, Optional<GymSummary> gym) {
    return challenge.statusOn(GymTime.earliestNow(gym).toLocalDate(), GymTime.latestNow(gym).toLocalDate());
  }
}
