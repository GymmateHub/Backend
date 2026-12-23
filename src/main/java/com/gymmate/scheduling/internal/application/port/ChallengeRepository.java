package com.gymmate.scheduling.internal.application.port;

import com.gymmate.scheduling.internal.domain.Challenge;
import com.gymmate.scheduling.internal.domain.ChallengeProgress;
import com.gymmate.shared.application.port.DomainRepository;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface ChallengeRepository extends DomainRepository<Challenge, UUID> {

  /** The gym's challenges, latest start first. */
  List<Challenge> findByGymId(UUID gymId);

  /** The challenges the member joined, latest start first. */
  List<Challenge> findByParticipant(UUID memberId);

  /** Adds the member; does nothing when they already take part. */
  void addParticipant(UUID challengeId, UUID memberId);

  /** Removes the member; does nothing when they don't take part. */
  void removeParticipant(UUID challengeId, UUID memberId);

  /** Participants per challenge; a challenge without any is left out. */
  Map<UUID, Long> countParticipants(Collection<UUID> challengeIds);

  /** Everyone in the challenge, most classes attended first. */
  List<ChallengeProgress> findProgressByChallenge(UUID challengeId);

  /** The member's progress in every challenge they joined. */
  List<ChallengeProgress> findProgressByMember(UUID memberId);
}
