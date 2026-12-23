package com.gymmate.scheduling.internal.infrastructure.persistence;

import java.util.UUID;
import java.util.Optional;
import java.util.List;
import org.springframework.stereotype.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.JpaRepository;

@Repository
/**
 * Gym queries filter on the class's own gym_id. They used to join class_categories, which
 * silently dropped every class created without a category (the category is optional).
 */
public interface GymClassJpaRepository extends JpaRepository<GymClassJpaEntity, UUID> {

    @Query("SELECT CASE WHEN COUNT(gc) > 0 THEN true ELSE false END FROM GymClass gc WHERE gc.gymId = :gymId AND gc.name = :name")
    boolean existsByGymIdAndName(@Param("gymId") UUID gymId, @Param("name") String name);

    @Query("SELECT COUNT(gc) FROM GymClass gc WHERE gc.gymId = :gymId")
    long countByGymId(@Param("gymId") UUID gymId);

    @Query("SELECT gc FROM GymClass gc WHERE gc.gymId = :gymId AND gc.name = :name")
    Optional<GymClassJpaEntity> findByGymIdAndName(@Param("gymId") UUID gymId, @Param("name") String name);

    @Query("SELECT gc FROM GymClass gc WHERE gc.gymId = :gymId AND gc.active = true")
    List<GymClassJpaEntity> findActiveByGymId(@Param("gymId") UUID gymId);

    // Native, so it isn't limited to the gym in the caller's token: check the gym's organisation first.
    @Query(nativeQuery = true, value = "SELECT * FROM classes WHERE gym_id = :gymId")
    List<GymClassJpaEntity> findByGymId(@Param("gymId") UUID gymId);

    List<GymClassJpaEntity> findByCategoryId(UUID categoryId);
}
