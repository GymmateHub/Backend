package com.gymmate.directory.internal.application;

import com.gymmate.directory.internal.application.dto.GymCard;
import com.gymmate.directory.internal.application.dto.GymPage;
import com.gymmate.directory.internal.application.dto.GymSearchPage;
import com.gymmate.identity.api.IdentityApi;
import com.gymmate.membership.api.MembershipApi;
import com.gymmate.organisation.api.OrganisationApi;
import com.gymmate.organisation.api.dto.DirectoryEntry;
import com.gymmate.scheduling.api.ClassesFacade;
import com.gymmate.shared.exception.BadRequestException;
import com.gymmate.shared.exception.NotFoundException;
import com.gymmate.shared.multitenancy.TenantScope;
import com.gymmate.whitelabel.api.WhitelabelApi;
import com.gymmate.whitelabel.api.dto.WhitelabelBrand;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.text.Normalizer;
import java.time.Duration;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Answers the public directory from memory. The listed gyms are read from the database at most
 * once a minute and each gym's page once per reading, however many requests arrive; searches and
 * unknown codes never reach the database.
 */
@Service
@RequiredArgsConstructor
public class DirectoryService {

    static final int PAGE_SIZE = 20;
    static final int MAX_PAGE = 50;
    static final int MAX_QUERY = 60;
    private static final Duration FRESH = Duration.ofMinutes(1);
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");

    private final OrganisationApi organisations;
    private final WhitelabelApi whitelabel;
    private final ClassesFacade classes;
    private final MembershipApi memberships;
    private final IdentityApi identity;

    private volatile Reading reading;

    /** Listed gyms whose names or cities contain every word of {@code query}, by name. */
    public GymSearchPage search(String query, int page) {
        if (page < 1 || page > MAX_PAGE) {
            throw new BadRequestException("page must be between 1 and " + MAX_PAGE);
        }
        if (query != null && query.length() > MAX_QUERY) {
            throw new BadRequestException("Search with at most " + MAX_QUERY + " characters");
        }
        List<String> words = Arrays.stream(plain(query).split("\\s+")).filter(w -> !w.isEmpty()).toList();
        List<GymCard> found = current().listings().values().stream()
                .filter(listing -> words.stream().allMatch(listing.searchable()::contains))
                .skip((long) (page - 1) * PAGE_SIZE)
                .limit(PAGE_SIZE + 1L)
                .map(Listing::card)
                .toList();
        return new GymSearchPage(found.stream().limit(PAGE_SIZE).toList(),
                found.size() > PAGE_SIZE && page < MAX_PAGE);
    }

    /** @throws NotFoundException the same whether the code is unknown, unlisted or suspended */
    public GymPage gym(String code) {
        Reading now = current();
        Listing listing = now.listings().get(code.toLowerCase(Locale.ROOT));
        if (listing == null) {
            throw new NotFoundException("This gym isn't in the directory.");
        }
        return now.pages().computeIfAbsent(listing.card().code(), c -> readPage(listing));
    }

    /** Forgets what was read, so that a change of listing shows at once. */
    public synchronized void refresh() {
        reading = null;
    }

    private Reading current() {
        Reading now = reading;
        return now != null && now.isFresh() ? now : readAgain();
    }

    /** Synchronized with {@link #refresh} so that a reading begun before a change can't outlive it. */
    private synchronized Reading readAgain() {
        if (reading == null || !reading.isFresh()) {
            reading = new Reading(readListings(), new ConcurrentHashMap<>(), System.nanoTime());
        }
        return reading;
    }

    private Map<String, Listing> readListings() {
        // No tenant: a signed-in caller's organisation would otherwise filter what everyone sees.
        try (TenantScope ignored = TenantScope.activate(null, null)) {
            // One brand lookup per listed organisation, once a minute: batch it when there are thousands.
            return organisations.listDirectory().stream()
                    .map(entry -> toListing(entry,
                            whitelabel.findBrand(entry.organisationId(), entry.gyms().getFirst().id())))
                    .sorted(Comparator.comparing((Listing l) -> plain(l.card().name())).thenComparing(l -> l.card().code()))
                    .collect(Collectors.toMap(l -> l.card().code(), l -> l, (a, b) -> a, LinkedHashMap::new));
        }
    }

    private static Listing toListing(DirectoryEntry entry, WhitelabelBrand brand) {
        DirectoryEntry.Gym home = entry.gyms().getFirst();
        String name = StringUtils.hasText(brand.brandName()) ? brand.brandName().strip() : home.name();
        GymCard card = new GymCard(entry.code(), name,
                StringUtils.hasText(brand.logoUrl()) ? brand.logoUrl() : home.logoUrl(),
                home.galleryUrls().stream().findFirst().orElse(null),
                home.city(), home.state(), home.country(), home.facilities(), entry.gyms().size());
        String searchable = Stream.concat(Stream.of(name),
                        entry.gyms().stream().flatMap(g -> Stream.of(g.name(), g.city(), g.state())
                                .filter(StringUtils::hasText)))
                .map(DirectoryService::plain).collect(Collectors.joining("\n"));
        return new Listing(entry, brand, card, searchable);
    }

    private GymPage readPage(Listing listing) {
        try (TenantScope ignored = TenantScope.activate(null, null)) {
            DirectoryEntry entry = listing.entry();
            WhitelabelBrand brand = listing.brand();
            DirectoryEntry.Gym home = entry.gyms().getFirst();
            return new GymPage(entry.code(), listing.card().name(), listing.card().logoUrl(),
                    brand.primaryColor(), brand.secondaryColor(), brand.supportEmail(), brand.supportPhone(),
                    toLocation(home),
                    entry.gyms().stream().skip(1).map(DirectoryService::toLocation).toList(),
                    classes.listActiveClasses(home.id()),
                    memberships.listActivePlans(home.id()),
                    identity.listTeam(entry.organisationId()));
        }
    }

    private static GymPage.Location toLocation(DirectoryEntry.Gym gym) {
        return new GymPage.Location(gym.name(), gym.description(), gym.street(), gym.city(), gym.state(),
                gym.postalCode(), gym.country(), gym.website(), gym.currency(), gym.businessHours(),
                gym.galleryUrls(), gym.facilities());
    }

    /** Lower case without accents, so "Sao" finds "São". */
    private static String plain(String text) {
        return text == null ? "" : MARKS.matcher(Normalizer.normalize(text, Normalizer.Form.NFD)).replaceAll("")
                .toLowerCase(Locale.ROOT).strip();
    }

    private record Listing(DirectoryEntry entry, WhitelabelBrand brand, GymCard card, String searchable) {
    }

    /** What one reading found, by code in name order, and the pages opened since. */
    private record Reading(Map<String, Listing> listings, Map<String, GymPage> pages, long readAt) {
        boolean isFresh() {
            return System.nanoTime() - readAt < FRESH.toNanos();
        }
    }
}
