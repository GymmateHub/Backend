package com.gymmate.organisation.internal.application.dto;

import com.gymmate.organisation.internal.domain.Gym;
import com.gymmate.shared.constants.GymStatus;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * DTO for gym responses as a record.
 *
 * @param galleryUrls photo gallery image URLs in display order; {@code []} when the gym has
 *                    none, never null
 * @param facilities  facility keys ({@link com.gymmate.organisation.internal.domain.GymFacility})
 *                    in catalog order; {@code []} when the gym lists none, never null
 */
public record GymResponse(
        UUID id,
        String name,
        String description,
        AddressResponse address,
        String contactEmail,
        String contactPhone,
        UUID organisationId,
        GymStatus status,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        boolean active,
        String website,
        String logoUrl,
        String currency,
        String timezone,
        String businessHours,
        List<String> galleryUrls,
        List<String> facilities) {

    public static GymResponse fromEntity(Gym gym) {
        AddressResponse addressResponse = null;
        if (gym.getAddress() != null || gym.getCity() != null) {
            addressResponse = new AddressResponse(
                    gym.getAddress(),
                    gym.getCity(),
                    gym.getState(),
                    gym.getPostalCode(),
                    gym.getCountry());
        }

        return new GymResponse(
                gym.getId(),
                gym.getName(),
                gym.getDescription(),
                addressResponse,
                gym.getContactEmail(),
                gym.getContactPhone(),
                gym.getOrganisationId(),
                gym.getStatus(),
                gym.getCreatedAt(),
                gym.getUpdatedAt(),
                gym.isActive(),
                gym.getWebsite(),
                gym.getLogoUrl(),
                gym.getCurrency(),
                gym.getTimezone(),
                gym.getBusinessHours(),
                gym.galleryUrlList(),
                gym.facilityList());
    }

    public record AddressResponse(
            String street,
            String city,
            String state,
            String postalCode,
            String country) {
    }
}
