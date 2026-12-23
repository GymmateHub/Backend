package com.gymmate.organisation.internal.domain;

import com.gymmate.shared.exception.DomainException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GymFacilityTest {

    @Test
    void keysAreTheLowercaseNames() {
        assertThat(GymFacility.STEAM_BATH.key()).isEqualTo("steam_bath");
        assertThat(GymFacility.WIFI.key()).isEqualTo("wifi");
    }

    @Test
    void storesTheFacilitiesInCatalogOrder_whateverOrderTheyAreSentIn() {
        assertThat(GymFacility.normalise(List.of("parking", "sauna", "changing_rooms")))
                .containsExactly("sauna", "changing_rooms", "parking");
    }

    @Test
    void trimsAndIgnoresCase_andDropsDuplicates() {
        assertThat(GymFacility.normalise(List.of("lockers", " Sauna ", "SAUNA", "sauna")))
                .containsExactly("sauna", "lockers");
    }

    @Test
    void anEmptyListClearsThem() {
        assertThat(GymFacility.normalise(List.of())).isEmpty();
    }

    @Test
    void acceptsTheWholeCatalog() {
        List<String> all = Arrays.stream(GymFacility.values()).map(GymFacility::key).toList();
        assertThat(GymFacility.normalise(all.reversed())).isEqualTo(all);
    }

    @Test
    void rejectsAMissingList() {
        assertThatThrownBy(() -> GymFacility.normalise(null))
                .isInstanceOf(DomainException.class)
                .hasMessage("facilities is required (send [] to clear them)");
    }

    @ParameterizedTest
    @ValueSource(strings = {"spa", "steam bath", "steam-bath", "sauna,parking", "<b>pool</b>"})
    void rejectsAnythingOutsideTheCatalog_namingTheEntry(String key) {
        assertThatThrownBy(() -> GymFacility.normalise(List.of("sauna", key)))
                .isInstanceOf(DomainException.class)
                .hasMessage("facilities[1] is not a known facility");
    }

    @Test
    void rejectsBlankAndNullEntries() {
        assertThatThrownBy(() -> GymFacility.normalise(List.of("  ")))
                .isInstanceOf(DomainException.class)
                .hasMessage("facilities[0] is blank");
        assertThatThrownBy(() -> GymFacility.normalise(Arrays.asList("sauna", null)))
                .isInstanceOf(DomainException.class)
                .hasMessage("facilities[1] is blank");
    }

    @Test
    void theGymKeepsTheNormalisedList() {
        Gym gym = new Gym("Acme", null, "owner@acme.test", "+2341000", UUID.randomUUID());
        assertThat(gym.facilityList()).isEmpty();

        gym.replaceFacilities(List.of("wifi", "Showers"));
        assertThat(gym.facilityList()).containsExactly("showers", "wifi");

        gym.replaceFacilities(List.of());
        assertThat(gym.facilityList()).isEmpty();
    }

    @Test
    void aRejectedListLeavesTheGymUnchanged() {
        Gym gym = new Gym("Acme", null, "owner@acme.test", "+2341000", UUID.randomUUID());
        gym.replaceFacilities(List.of("sauna"));

        assertThatThrownBy(() -> gym.replaceFacilities(List.of("parking", "spa"))).isInstanceOf(DomainException.class);
        assertThat(gym.facilityList()).containsExactly("sauna");
    }
}
