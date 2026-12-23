package com.gymmate.scheduling.internal.infrastructure.persistence;

import com.gymmate.scheduling.internal.application.port.ChallengeRepository;
import com.gymmate.scheduling.internal.domain.Challenge;
import com.gymmate.scheduling.internal.domain.ChallengeProgress;
import com.gymmate.scheduling.internal.infrastructure.persistence.ChallengeJpaRepository.ParticipantCountRow;
import com.gymmate.scheduling.internal.infrastructure.persistence.ChallengeJpaRepository.ProgressRow;
import com.gymmate.shared.infrastructure.persistence.DomainPersistenceContexts;
import com.gymmate.shared.infrastructure.persistence.JpaDomainRepositoryAdapter;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Persistence adapter implementing {@link ChallengeRepository} with Spring Data JPA; CRUD comes
 * from {@link JpaDomainRepositoryAdapter}, only the Challenge finders and participants live here.
 */
@Component
@Transactional
public class ChallengeRepositoryAdapter extends JpaDomainRepositoryAdapter<Challenge, UUID, ChallengeJpaRepository>
        implements ChallengeRepository {

    public ChallengeRepositoryAdapter(ChallengeJpaRepository jpaRepository, DomainPersistenceContexts contexts) {
        super(jpaRepository, contexts);
    }

    @Override
    public List<Challenge> findByGymId(UUID gymId) {
        return this.<List<Challenge>>fromJpa(jpaRepository.findByGymId(gymId));
    }

    @Override
    public List<Challenge> findByParticipant(UUID memberId) {
        return this.<List<Challenge>>fromJpa(jpaRepository.findByParticipant(memberId));
    }

    @Override
    public void addParticipant(UUID challengeId, UUID memberId) {
        jpaRepository.addParticipant(challengeId, memberId, LocalDateTime.now());
    }

    @Override
    public void removeParticipant(UUID challengeId, UUID memberId) {
        jpaRepository.removeParticipant(challengeId, memberId);
    }

    @Override
    public Map<UUID, Long> countParticipants(Collection<UUID> challengeIds) {
        if (challengeIds.isEmpty()) return Map.of();
        return jpaRepository.countParticipants(challengeIds).stream()
                .collect(Collectors.toMap(ParticipantCountRow::getChallengeId, ParticipantCountRow::getParticipants));
    }

    @Override
    public List<ChallengeProgress> findProgressByChallenge(UUID challengeId) {
        return jpaRepository.findProgressByChallenge(challengeId).stream().map(ChallengeRepositoryAdapter::progress).toList();
    }

    @Override
    public List<ChallengeProgress> findProgressByMember(UUID memberId) {
        return jpaRepository.findProgressByMember(memberId).stream().map(ChallengeRepositoryAdapter::progress).toList();
    }

    private static ChallengeProgress progress(ProgressRow row) {
        return new ChallengeProgress(row.getChallengeId(), row.getMemberId(), row.getJoinedAt(), row.getClassesAttended());
    }
}
