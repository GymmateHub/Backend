package com.gymmate.scheduling.internal.application;

import com.gymmate.scheduling.api.ClassesFacade;
import com.gymmate.scheduling.api.dto.ClassInfo;
import com.gymmate.scheduling.internal.application.port.ClassBookingRepository;
import com.gymmate.scheduling.internal.application.port.ClassCategoryRepository;
import com.gymmate.scheduling.internal.application.port.ClassScheduleRepository;
import com.gymmate.scheduling.internal.application.port.GymClassRepository;
import com.gymmate.scheduling.internal.domain.ClassCategory;
import com.gymmate.shared.constants.BookingStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ClassesFacadeImpl implements ClassesFacade {

    private final GymClassRepository gymClassRepository;
    private final ClassCategoryRepository classCategoryRepository;
    private final ClassScheduleRepository classScheduleRepository;
    private final ClassBookingRepository classBookingRepository;

    @Override
    public List<ClassInfo> listActiveClasses(UUID gymId) {
        Map<UUID, String> categories = classCategoryRepository.findByGymId(gymId).stream()
                .collect(Collectors.toMap(ClassCategory::getId, ClassCategory::getName));
        return gymClassRepository.findActiveByGymId(gymId).stream()
                .map(c -> new ClassInfo(c.getName(), c.getDescription(),
                        c.getCategoryId() == null ? null : categories.get(c.getCategoryId()),
                        c.getDurationMinutes(), c.getPrice(), c.getSkillLevel(), c.getImageUrl()))
                .sorted(Comparator.comparing(ClassInfo::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    @Override
    public long countByGymId(UUID gymId) {
        return gymClassRepository.countByGymId(gymId);
    }

    @Override
    public long countByGymIdAndStartTimeBetween(UUID gymId, LocalDateTime startTime, LocalDateTime endTime) {
        return classScheduleRepository.countByGymIdAndStartTimeBetween(gymId, startTime, endTime);
    }

    @Override
    public long countByGymIdAndDateRange(UUID gymId, LocalDateTime startDate, LocalDateTime endDate) {
        return classBookingRepository.countByGymIdAndDateRange(gymId, startDate, endDate);
    }

    @Override
    public long countByGymIdAndStatusAndDateRange(UUID gymId, BookingStatus status, LocalDateTime startDate,
            LocalDateTime endDate) {
        return classBookingRepository.countByGymIdAndStatusAndDateRange(gymId, status, startDate, endDate);
    }

    @Override
    public List<Object[]> countBookingsByClassForGym(UUID gymId, LocalDateTime startDate, LocalDateTime endDate) {
        return classBookingRepository.countBookingsByClassForGym(gymId, startDate, endDate);
    }

    @Override
    public List<Object[]> countBookingsByDayOfWeek(UUID gymId, LocalDateTime startDate, LocalDateTime endDate) {
        return classBookingRepository.countBookingsByDayOfWeek(gymId, startDate, endDate);
    }

    @Override
    public List<Object[]> countBookingsByTimeSlot(UUID gymId, LocalDateTime startDate, LocalDateTime endDate) {
        return classBookingRepository.countBookingsByTimeSlot(gymId, startDate, endDate);
    }
}
