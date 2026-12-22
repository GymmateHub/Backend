package com.gymmate.organisation.internal.domain;

import com.gymmate.shared.exception.DomainException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GymGalleryTest {

    @Test
    void keepsTheOrderAndTrimsEachUrl() {
        assertThat(GymGallery.normalise(List.of("  https://cdn.test/a.jpg ", "https://cdn.test/b.jpg\n")))
                .containsExactly("https://cdn.test/a.jpg", "https://cdn.test/b.jpg");
    }

    @Test
    void anEmptyListClearsTheGallery() {
        assertThat(GymGallery.normalise(List.of())).isEmpty();
    }

    @Test
    void dropsExactDuplicatesAfterTrimming_keepingTheFirst() {
        assertThat(GymGallery.normalise(List.of(
                "https://cdn.test/b.jpg", "https://cdn.test/a.jpg", " https://cdn.test/b.jpg", "https://cdn.test/a.jpg")))
                .containsExactly("https://cdn.test/b.jpg", "https://cdn.test/a.jpg");
    }

    @Test
    void urlsDifferingOnlyInCase_areNotDuplicates() {
        assertThat(GymGallery.normalise(List.of("https://cdn.test/A.jpg", "https://cdn.test/a.jpg"))).hasSize(2);
    }

    @Test
    void acceptsTwelveImages() {
        assertThat(GymGallery.normalise(urls(12))).hasSize(12);
    }

    @Test
    void rejectsMoreThanTwelveEntries_evenWhenSomeAreDuplicates() {
        assertThatThrownBy(() -> GymGallery.normalise(urls(13)))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("at most 12");

        List<String> withDuplicate = new ArrayList<>(urls(12));
        withDuplicate.add(withDuplicate.getFirst());
        assertThatThrownBy(() -> GymGallery.normalise(withDuplicate)).isInstanceOf(DomainException.class);
    }

    @Test
    void acceptsAUrlOfExactly500Characters_andRejects501() {
        String prefix = "https://cdn.test/";
        String exactly500 = prefix + "a".repeat(500 - prefix.length());
        assertThat(GymGallery.normalise(List.of(exactly500))).containsExactly(exactly500);

        assertThatThrownBy(() -> GymGallery.normalise(List.of(exactly500 + "a")))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("galleryUrls[0]")
                .hasMessageContaining("500");
    }

    @Test
    void theLengthLimitAppliesAfterTrimming() {
        String prefix = "https://cdn.test/";
        String exactly500 = prefix + "a".repeat(500 - prefix.length());
        assertThat(GymGallery.normalise(List.of("   " + exactly500 + "   "))).containsExactly(exactly500);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://cdn.test/a.jpg",
            "ftp://cdn.test/a.jpg",
            "javascript:alert(1)",
            "data:image/png;base64,AAAA",
            "file:///etc/passwd",
            "//cdn.test/a.jpg",
            "cdn.test/a.jpg",
            "https:cdn.test/a.jpg",
            "https:///a.jpg",
            "https://",
            "https://cdn.test/a b.jpg",
            "not a url"})
    void rejectsAnythingButAnAbsoluteHttpsUrl(String url) {
        assertThatThrownBy(() -> GymGallery.normalise(List.of("https://cdn.test/ok.jpg", url)))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("galleryUrls[1]");
    }

    @Test
    void theSchemeIsCaseInsensitive() {
        assertThat(GymGallery.normalise(List.of("HTTPS://cdn.test/a.jpg"))).containsExactly("HTTPS://cdn.test/a.jpg");
    }

    @Test
    void acceptsHostsJavaCannotParseAsHostNames() {
        assertThat(GymGallery.normalise(List.of("https://my_bucket.s3.amazonaws.com/a.jpg"))).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\t\n"})
    void rejectsBlankEntries(String blank) {
        assertThatThrownBy(() -> GymGallery.normalise(List.of(blank)))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("galleryUrls[0] is blank");
    }

    @Test
    void rejectsNullEntriesAndANullList() {
        assertThatThrownBy(() -> GymGallery.normalise(Arrays.asList("https://cdn.test/a.jpg", null)))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("galleryUrls[1] is blank");
        assertThatThrownBy(() -> GymGallery.normalise(null)).isInstanceOf(DomainException.class);
    }

    @Test
    void gym_replaceGallery_storesTheNormalisedList_andANewGymHasAnEmptyGallery() {
        Gym gym = new Gym("Iron Temple", "Main", "owner@example.com", "+2348000000000", UUID.randomUUID());
        assertThat(gym.galleryUrlList()).isEmpty();
        assertThat(gym.getGalleryUrls()).isNotNull().isEmpty();

        gym.replaceGallery(List.of(" https://cdn.test/a.jpg", "https://cdn.test/a.jpg", "https://cdn.test/b.jpg"));
        assertThat(gym.galleryUrlList()).containsExactly("https://cdn.test/a.jpg", "https://cdn.test/b.jpg");

        gym.replaceGallery(List.of());
        assertThat(gym.galleryUrlList()).isEmpty();
    }

    @Test
    void gym_replaceGallery_leavesTheGalleryUnchangedWhenRejected() {
        Gym gym = Gym.builder().build();
        gym.replaceGallery(List.of("https://cdn.test/a.jpg"));

        assertThatThrownBy(() -> gym.replaceGallery(List.of("https://cdn.test/b.jpg", "http://cdn.test/c.jpg")))
                .isInstanceOf(DomainException.class);
        assertThat(gym.galleryUrlList()).containsExactly("https://cdn.test/a.jpg");
    }

    private static List<String> urls(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(i -> "https://cdn.test/" + i + ".jpg").toList();
    }
}
