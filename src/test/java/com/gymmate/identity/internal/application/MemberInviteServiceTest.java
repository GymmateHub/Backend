package com.gymmate.identity.internal.application;

import com.gymmate.configuration.api.MessageTemplateConfigApi;
import com.gymmate.configuration.api.dto.RenderedEmail;
import com.gymmate.identity.api.spi.GymDirectory;
import com.gymmate.identity.internal.application.dto.MemberInviteResponse;
import com.gymmate.identity.internal.application.port.MemberRepository;
import com.gymmate.identity.internal.application.port.UserRepository;
import com.gymmate.identity.internal.domain.Member;
import com.gymmate.identity.internal.domain.User;
import com.gymmate.notification.api.EmailApi;
import com.gymmate.shared.constants.UserRole;
import com.gymmate.shared.constants.UserStatus;
import com.gymmate.shared.exception.ConflictException;
import com.gymmate.shared.exception.DomainException;
import com.gymmate.shared.exception.ResourceNotFoundException;
import com.gymmate.shared.exception.TooManyRequestsException;
import com.gymmate.shared.multitenancy.TenantContext;
import com.gymmate.whitelabel.api.WhitelabelApi;
import com.gymmate.whitelabel.api.dto.WhitelabelBrand;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MemberInviteServiceTest {

    private final MemberRepository members = mock(MemberRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final PasswordService passwords = mock(PasswordService.class);
    private final PasswordPolicyService policy = mock(PasswordPolicyService.class);
    private final GymDirectory gyms = mock(GymDirectory.class);
    private final WhitelabelApi whitelabel = mock(WhitelabelApi.class);
    private final MessageTemplateConfigApi templates = mock(MessageTemplateConfigApi.class);
    private final EmailApi email = mock(EmailApi.class);

    private final UUID org = UUID.randomUUID();
    private final UUID gymId = UUID.randomUUID();
    private Member member;
    private User user;

    @BeforeEach
    void setUp() {
        TenantContext.setCurrentTenantId(org);
        user = User.builder().email("ada@example.com").firstName("Ada").lastName("Lovelace")
                .role(UserRole.MEMBER).status(UserStatus.ACTIVE).passwordHash("random").build();
        user.setId(UUID.randomUUID());
        member = Member.builder().userId(user.getId()).membershipNumber("IT-000482").build();
        member.setId(UUID.randomUUID());
        member.setOrganisationId(org);
        member.setGymId(gymId);

        when(members.findById(member.getId())).thenReturn(Optional.of(member));
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        when(gyms.getGymSummary(gymId)).thenReturn(new GymDirectory.GymSummary(gymId, "Iron Temple Lekki", org));
        when(whitelabel.findBrand(org, gymId)).thenReturn(new WhitelabelBrand(null, null, null, null, null, null));
        when(passwords.encode(anyString())).thenAnswer(call -> "hash:" + call.getArgument(0));
        when(templates.renderEmail(eq(MemberInviteService.TEMPLATE_KEY), eq(org), anyMap()))
                .thenReturn(new RenderedEmail(MemberInviteService.TEMPLATE_KEY, "Welcome", "<p>body</p>", null, true, true));
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    private MemberInviteService service(String downloadUrl, String iosUrl, String androidUrl) {
        return new MemberInviteService(members, users, passwords, policy, gyms, whitelabel, templates, email,
                "GymMateHub", downloadUrl, iosUrl, androidUrl, 7);
    }

    private MemberInviteService service() {
        return service("", "", "");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> renderedVariables() {
        ArgumentCaptor<Map<String, Object>> vars = ArgumentCaptor.forClass(Map.class);
        verify(templates).renderEmail(eq(MemberInviteService.TEMPLATE_KEY), eq(org), vars.capture());
        return vars.getValue();
    }

    @Test
    void issuesATemporaryPasswordAndEmailsIt() {
        Instant before = Instant.now();

        MemberInviteResponse sent = service().sendLoginDetails(member.getId());

        Map<String, Object> vars = renderedVariables();
        String temporary = (String) vars.get("temporaryPassword");
        assertThat(temporary).matches("[a-z2-9]{5}-[a-z2-9]{5}-[a-z2-9]{5}");
        assertThat(vars).containsEntry("email", "ada@example.com")
                .containsEntry("firstName", "Ada")
                .containsEntry("gymName", "Iron Temple Lekki")
                .containsEntry("membershipNumber", "IT-000482")
                .containsEntry("validDays", 7)
                .containsEntry("appName", "GymMateHub");

        assertThat(user.getPasswordHash()).isEqualTo("hash:" + temporary);
        assertThat(user.isMustChangePassword()).isTrue();
        assertThat(user.getTemporaryPasswordExpiresAt())
                .isBetween(before.plus(Duration.ofDays(7)), Instant.now().plus(Duration.ofDays(7)));
        verify(users).save(user);
        verify(policy).addToPasswordHistory(user.getId(), "hash:" + temporary);
        verify(email).sendHtmlEmail("ada@example.com", "Welcome", "<p>body</p>");

        assertThat(sent.email()).isEqualTo("ada@example.com");
        assertThat(sent.expiresAt()).isEqualTo(user.getTemporaryPasswordExpiresAt());
    }

    @Test
    void temporaryPasswordsDiffer() {
        MemberInviteService service = service();
        assertThat(service.newTemporaryPassword()).isNotEqualTo(service.newTemporaryPassword());
    }

    @Test
    void theGymsBrandNameAndContactsAreUsed() {
        when(whitelabel.findBrand(org, gymId)).thenReturn(new WhitelabelBrand(
                "Iron Temple", "https://cdn.example/logo.png", "#DC2626", null, "help@irontemple.com", "+234 800 000 0001"));

        service("https://get.gymmatehub.com/app", "", "").sendLoginDetails(member.getId());

        Map<String, Object> vars = renderedVariables();
        assertThat(vars.get("gymName")).isEqualTo("Iron Temple");
        assertThat((String) vars.get("gymLogoHtml")).contains("src=\"https://cdn.example/logo.png\"").contains("alt=\"Iron Temple\"");
        assertThat((String) vars.get("gymContactHtml"))
                .contains("href=\"mailto:help@irontemple.com\"")
                .contains("href=\"tel:+2348000000001\"")
                .contains(">+234 800 000 0001<");
        assertThat((String) vars.get("memberAppLinksHtml")).contains("background:#DC2626").contains("color:#FFFFFF");
    }

    @Test
    void resendsWhileTheTemporaryPasswordIsUnused() {
        user.issueTemporaryPassword("old", Instant.now().plus(Duration.ofDays(3)));
        user.setCredentialsChangedAt(Instant.now().minus(Duration.ofMinutes(5)));
        user.setLastLoginAt(LocalDateTime.now().minusDays(1));

        service().sendLoginDetails(member.getId());

        assertThat(user.getPasswordHash()).startsWith("hash:");
        verify(email).sendHtmlEmail(eq("ada@example.com"), anyString(), anyString());
    }

    @Test
    void refusesAMemberWhoAlreadyUsesTheirOwnPassword() {
        user.setLastLoginAt(LocalDateTime.now().minusDays(2));

        assertThatThrownBy(() -> service().sendLoginDetails(member.getId()))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("Ada already signs in to the app");
        assertThat(user.getPasswordHash()).isEqualTo("random");
        verifyNoInteractions(email);
    }

    @Test
    void refusesASecondSendWithinAMinute() {
        user.issueTemporaryPassword("old", Instant.now().plus(Duration.ofDays(7)));

        assertThatThrownBy(() -> service().sendLoginDetails(member.getId()))
                .isInstanceOf(TooManyRequestsException.class);
        assertThat(user.getPasswordHash()).isEqualTo("old");
        verifyNoInteractions(email);
    }

    @Test
    void anotherOrganisationsMemberIsNotFound() {
        TenantContext.setCurrentTenantId(UUID.randomUUID());

        assertThatThrownBy(() -> service().sendLoginDetails(member.getId()))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(users, never()).save(any());
        verifyNoInteractions(email);
    }

    @Test
    void onlyActiveMemberAccounts() {
        user.setRole(UserRole.STAFF);
        assertThatThrownBy(() -> service().sendLoginDetails(member.getId()))
                .isInstanceOf(DomainException.class).hasMessageContaining("member accounts");

        user.setRole(UserRole.MEMBER);
        user.setStatus(UserStatus.SUSPENDED);
        assertThatThrownBy(() -> service().sendLoginDetails(member.getId()))
                .isInstanceOf(DomainException.class).hasMessageContaining("isn't active");

        verify(users, never()).save(any());
        verifyNoInteractions(email);
    }

    @Test
    void aDisabledTemplateSendsNothingAndKeepsThePassword() {
        when(templates.renderEmail(eq(MemberInviteService.TEMPLATE_KEY), eq(org), anyMap()))
                .thenReturn(new RenderedEmail(MemberInviteService.TEMPLATE_KEY, "Welcome", "<p>body</p>", null, true, false));

        assertThatThrownBy(() -> service().sendLoginDetails(member.getId()))
                .isInstanceOf(DomainException.class).hasMessageContaining("turned off");
        assertThat(user.getPasswordHash()).isEqualTo("random");
        assertThat(user.isMustChangePassword()).isFalse();
        verifyNoInteractions(email);
    }

    // ---- HTML blocks ----

    @Test
    void oneDownloadLinkWinsOverStoreLinks() {
        String html = service("https://get.gymmatehub.com/app", "https://apps.apple.com/app/id1", "https://play.google.com/x")
                .appLinksHtml("#465FFF");
        assertThat(html).contains("href=\"https://get.gymmatehub.com/app\"").contains("Get the GymMateHub app")
                .doesNotContain("apps.apple.com").doesNotContain("play.google.com");
    }

    @Test
    void storeLinksWhenThereIsNoDownloadLink() {
        String html = service("", "https://apps.apple.com/app/id1", "https://play.google.com/store/apps/details?id=com.gymmatehub")
                .appLinksHtml("#465FFF");
        assertThat(html).contains("Download on the App Store").contains("Get it on Google Play")
                .contains("details?id=com.gymmatehub");
    }

    @Test
    void plainTextWhenNoLinksAreConfiguredOrTheyAreNotHttps() {
        String html = service("http://insecure.example/app", "javascript:alert(1)", "").appLinksHtml("#465FFF");
        assertThat(html).contains("Find the <strong>GymMateHub</strong> app in the App Store or Google Play")
                .doesNotContain("href");
    }

    @Test
    void valuesInHtmlBlocksAreEscaped() {
        assertThat(MemberInviteService.logoHtml("https://cdn.example/a.png\"onerror=\"x", "<b>Gym</b>"))
                .doesNotContain("<b>").contains("&lt;b&gt;Gym&lt;/b&gt;").doesNotContain("\"onerror");
        assertThat(MemberInviteService.logoHtml("http://cdn.example/a.png", "A & B"))
                .doesNotContain("<img").contains("A &amp; B");
        assertThat(MemberInviteService.contactHtml("Gym", "not an email<script>", "12"))
                .isEmpty();
    }

    @Test
    void buttonTextContrastsWithTheBrandColor() {
        assertThat(MemberInviteService.onColor("#FACC15")).isEqualTo("#101828");
        assertThat(MemberInviteService.onColor("#465FFF")).isEqualTo("#FFFFFF");
        assertThat(MemberInviteService.onColor("junk")).isEqualTo("#FFFFFF");
    }
}
