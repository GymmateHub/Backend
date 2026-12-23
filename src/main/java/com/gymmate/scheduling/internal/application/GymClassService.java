package com.gymmate.scheduling.internal.application;

import com.gymmate.scheduling.internal.domain.GymClass;
import com.gymmate.scheduling.internal.application.port.ClassCategoryRepository;
import com.gymmate.scheduling.internal.application.port.GymClassRepository;
import com.gymmate.organisation.api.OrganisationApi;
import com.gymmate.shared.exception.DomainException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional
public class GymClassService {
  private final GymClassRepository classRepository;
  private final ClassCategoryRepository categoryRepository;
  private final OrganisationApi organisationApi;

  public GymClass createClass(GymClass gymClass, UUID gymId) {
    requireGymCategory(gymClass.getCategoryId(), gymId);
    if (classRepository.existsByGymIdAndName(gymId, gymClass.getName())) {
      throw new DomainException("DUPLICATE_CLASS", "Class with this name already exists");
    }
    return classRepository.save(gymClass);
  }

  public GymClass getClass(UUID id) {
    return classRepository.findById(id).orElseThrow(() -> new DomainException("NOT_FOUND", "Gym class not found"));
  }

  public List<GymClass> listByGym(UUID gymId) {
    // Another organisation's gym counts as having none.
    return organisationApi.findGym(gymId).isPresent() ? classRepository.findByGymId(gymId) : List.of();
  }

  public GymClass updateClass(GymClass gymClass) {
    GymClass existing = getClass(gymClass.getId());
    existing.updateDetails(gymClass.getName(), gymClass.getDescription(), gymClass.getDurationMinutes());
    existing.updatePricing(gymClass.getPrice(), gymClass.getCreditsRequired());
    existing.updateCapacity(gymClass.getCapacity());
    if (!Objects.equals(existing.getCategoryId(), gymClass.getCategoryId())) {
      requireGymCategory(gymClass.getCategoryId(), existing.getGymId());
      existing.setCategoryId(gymClass.getCategoryId());
    }
    return classRepository.save(existing);
  }

  /** A class has one of its own gym's categories, or none. */
  private void requireGymCategory(UUID categoryId, UUID gymId) {
    if (categoryId == null) {
      return;
    }
    boolean gymsOwn = categoryRepository.findById(categoryId)
        .map(category -> gymId != null && gymId.equals(category.getGymId()))
        .orElse(false);
    if (!gymsOwn) {
      throw new DomainException("INVALID_CATEGORY", "Category must be one of the gym's categories");
    }
  }

  public void deleteClass(UUID id) {
    GymClass existing = getClass(id);
    classRepository.delete(existing);
  }
}
