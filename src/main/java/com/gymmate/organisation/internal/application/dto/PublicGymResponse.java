package com.gymmate.organisation.internal.application.dto;

import com.gymmate.organisation.internal.domain.Gym;

import java.util.List;
import java.util.UUID;

/**
 * What an unauthenticated visitor may see of a gym (the public directory).
 *
 * <p>Deliberately narrower than {@link GymResponse}: no contact email or phone (for gyms created
 * at sign-up these are the owner's own login email and phone), no organisation id, no status,
 * currency, timezone or other internal fields.
 */
public record PublicGymResponse(
        UUID id,
        String name,
        String description,
        GymResponse.AddressResponse address,
        String website,
        String logoUrl,
        List<String> galleryUrls) {

    public static PublicGymResponse fromEntity(Gym gym) {
        GymResponse.AddressResponse address = null;
        if (gym.getAddress() != null || gym.getCity() != null) {
            address = new GymResponse.AddressResponse(
                    gym.getAddress(), gym.getCity(), gym.getState(), gym.getPostalCode(), gym.getCountry());
        }
        return new PublicGymResponse(
                gym.getId(),
                gym.getName(),
                gym.getDescription(),
                address,
                gym.getWebsite(),
                gym.getLogoUrl(),
                gym.galleryUrlList());
    }
}
