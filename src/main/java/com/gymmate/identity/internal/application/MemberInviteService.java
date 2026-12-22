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
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.net.URI;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Gives a member added by staff a way into the member app: a temporary password, emailed with
 * their sign-in email and where to get the app. Signing in with it returns
 * {@code passwordChangeRequired} and no tokens until the member chooses their own password
 * (see {@code AuthenticationService.authenticate}).
 *
 * <p>Only for MEMBER accounts that have not started using the app with a password of their own:
 * once they have, a new temporary password would lock them out, and "Forgot password?" in the
 * app is the way back in.
 */
@Slf4j
@Service
public class MemberInviteService {

    static final String TEMPLATE_KEY = "EMAIL_MEMBER_LOGIN_DETAILS";
    static final Duration RESEND_INTERVAL = Duration.ofMinutes(1);

    /** No 0/o, 1/l: easy to read in an email and to type on a phone (32 symbols, 15 of them: 75 bits). */
    private static final char[] PASSWORD_ALPHABET = "abcdefghijkmnpqrstuvwxyz23456789".toCharArray();
    private static final String DEFAULT_BRAND_COLOR = "#465FFF";

    private final MemberRepository memberRepository;
    private final UserRepository userRepository;
    private final PasswordService passwordService;
    private final PasswordPolicyService passwordPolicyService;
    private final GymDirectory gymDirectory;
    private final WhitelabelApi whitelabelApi;
    private final MessageTemplateConfigApi templates;
    private final EmailApi emailService;
    private final SecureRandom random = new SecureRandom();

    private final String appName;
    private final String downloadUrl;
    private final String iosUrl;
    private final String androidUrl;
    private final int validDays;

    public MemberInviteService(MemberRepository memberRepository,
                               UserRepository userRepository,
                               PasswordService passwordService,
                               PasswordPolicyService passwordPolicyService,
                               GymDirectory gymDirectory,
                               WhitelabelApi whitelabelApi,
                               MessageTemplateConfigApi templates,
                               EmailApi emailService,
                               @Value("${app.member-app.name:GymMateHub}") String appName,
                               @Value("${app.member-app.download-url:}") String downloadUrl,
                               @Value("${app.member-app.ios-url:}") String iosUrl,
                               @Value("${app.member-app.android-url:}") String androidUrl,
                               @Value("${app.member-invite.temporary-password-days:7}") int validDays) {
        this.memberRepository = memberRepository;
        this.userRepository = userRepository;
        this.passwordService = passwordService;
        this.passwordPolicyService = passwordPolicyService;
        this.gymDirectory = gymDirectory;
        this.whitelabelApi = whitelabelApi;
        this.templates = templates;
        this.emailService = emailService;
        this.appName = appName == null || appName.isBlank() ? "GymMateHub" : appName.strip();
        this.downloadUrl = httpsOrNull(downloadUrl);
        this.iosUrl = httpsOrNull(iosUrl);
        this.androidUrl = httpsOrNull(androidUrl);
        this.validDays = Math.max(1, validDays);
    }

    /**
     * Sets a new temporary password on the member's account and emails it. Any earlier temporary
     * password stops working. The email goes out once the transaction commits.
     *
     * @throws ResourceNotFoundException the member doesn't exist in the caller's organisation (404)
     * @throws DomainException           not a member account, account not active, or the organisation
     *                                   turned the email template off (400)
     * @throws ConflictException         the member already signs in with their own password (409)
     * @throws TooManyRequestsException  details were sent less than a minute ago (429)
     */
    @Transactional
    public MemberInviteResponse sendLoginDetails(UUID memberId) {
        Member member = memberRepository.findById(memberId)
                .orElseThrow(() -> new ResourceNotFoundException("Member", memberId.toString()));
        UUID organisationId = TenantContext.getCurrentTenantId();
        if (organisationId != null && !organisationId.equals(member.getOrganisationId())) {
            // Same answer as a member that doesn't exist: other organisations' ids reveal nothing.
            throw new ResourceNotFoundException("Member", memberId.toString());
        }
        User user = userRepository.findById(member.getUserId())
                .orElseThrow(() -> new ResourceNotFoundException("Member", memberId.toString()));

        if (user.getRole() != UserRole.MEMBER) {
            throw new DomainException("NOT_A_MEMBER_ACCOUNT",
                    "Login details can only be sent to member accounts.");
        }
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new DomainException("MEMBER_ACCOUNT_INACTIVE",
                    "This member's account isn't active, so they can't sign in to the app.");
        }
        if (!user.isMustChangePassword() && user.getLastLoginAt() != null) {
            throw new ConflictException(displayName(user) + " already signs in to the app with their own password. "
                    + "They can use Forgot password? in the app if they've forgotten it.");
        }
        Instant now = Instant.now();
        if (user.isMustChangePassword() && user.getCredentialsChangedAt() != null
                && user.getCredentialsChangedAt().isAfter(now.minus(RESEND_INTERVAL))) {
            throw new TooManyRequestsException(
                    "Login details were sent to this member less than a minute ago. Try again in a minute.");
        }

        String temporaryPassword = newTemporaryPassword();
        UUID gymId = member.getGymId();
        WhitelabelBrand brand = whitelabelApi.findBrand(member.getOrganisationId(), gymId);
        String gymName = firstText(brand.brandName(), gymName(gymId), "your gym");

        RenderedEmail email = templates.renderEmail(TEMPLATE_KEY, member.getOrganisationId(),
                variables(user, member, gymName, brand, temporaryPassword));
        if (!email.enabled()) {
            throw new DomainException("MEMBER_LOGIN_EMAIL_DISABLED",
                    "The member login details email is turned off in your message templates, so nothing was sent.");
        }

        Instant expiresAt = now.plus(Duration.ofDays(validDays));
        String hash = passwordService.encode(temporaryPassword);
        user.issueTemporaryPassword(hash, expiresAt);
        userRepository.save(user);
        // The member can't keep the temporary password as their own one.
        passwordPolicyService.addToPasswordHistory(user.getId(), hash);

        String to = user.getEmail();
        afterCommit(() -> emailService.sendHtmlEmail(to, email.subject(), email.htmlBody()));
        log.info("Member login details issued for member {} (user {})", member.getId(), user.getId());
        return new MemberInviteResponse(to, expiresAt);
    }

    private Map<String, Object> variables(User user, Member member, String gymName, WhitelabelBrand brand,
                                          String temporaryPassword) {
        Map<String, Object> vars = new HashMap<>();
        vars.put("firstName", firstText(user.getFirstName(), "there"));
        vars.put("gymName", gymName);
        vars.put("appName", appName);
        vars.put("email", user.getEmail());
        vars.put("temporaryPassword", temporaryPassword);
        vars.put("validDays", validDays);
        vars.put("membershipNumber", firstText(member.getMembershipNumber(), "-"));
        String brandColor = brand.primaryColor() != null ? brand.primaryColor() : DEFAULT_BRAND_COLOR;
        vars.put("memberAppLinksHtml", appLinksHtml(brandColor));
        vars.put("gymLogoHtml", logoHtml(brand.logoUrl(), gymName));
        vars.put("gymContactHtml", contactHtml(gymName, brand.supportEmail(), brand.supportPhone()));
        return vars;
    }

    // ---- HTML blocks (trusted by the template renderer, so every value is escaped here) ----

    String appLinksHtml(String brandColor) {
        String button = "display:inline-block;background:" + brandColor + ";color:" + onColor(brandColor)
                + ";padding:12px 20px;border-radius:10px;font-weight:bold;text-decoration:none;margin:0 8px 8px 0;";
        if (downloadUrl != null) {
            return "<p style=\"margin:0;\">" + link(downloadUrl, "Get the " + appName + " app", button) + "</p>";
        }
        if (iosUrl != null || androidUrl != null) {
            StringBuilder html = new StringBuilder("<p style=\"margin:0;\">");
            if (iosUrl != null) {
                html.append(link(iosUrl, "Download on the App Store", button));
            }
            if (androidUrl != null) {
                html.append(link(androidUrl, "Get it on Google Play", button));
            }
            return html.append("</p>").toString();
        }
        return "<p style=\"margin:0;\">Find the <strong>" + esc(appName)
                + "</strong> app in the App Store or Google Play.</p>";
    }

    static String logoHtml(String logoUrl, String gymName) {
        String url = httpsOrNull(logoUrl);
        if (url == null) {
            return "<div style=\"font-size:20px;font-weight:bold;color:#101828;\">" + esc(gymName) + "</div>";
        }
        return "<img src=\"" + esc(url) + "\" alt=\"" + esc(gymName) + "\" height=\"48\" "
                + "style=\"height:48px;max-width:200px;display:block;border:0;\">";
    }

    static String contactHtml(String gymName, String supportEmail, String supportPhone) {
        String emailPart = supportEmail != null && supportEmail.strip().matches("[^\\s@<>\"']+@[^\\s@<>\"']+\\.[^\\s@<>\"']+")
                ? link("mailto:" + supportEmail.strip(), supportEmail.strip(), "color:#344054;")
                : null;
        String dial = supportPhone == null ? "" : supportPhone.replaceAll("[^0-9+]", "");
        String phonePart = dial.replace("+", "").length() >= 5
                ? link("tel:" + dial, supportPhone.strip(), "color:#344054;")
                : null;
        if (emailPart == null && phonePart == null) {
            return "";
        }
        String how = emailPart != null && phonePart != null ? emailPart + " or " + phonePart
                : emailPart != null ? emailPart : phonePart;
        return "<p style=\"margin:16px 0 0;font-size:14px;color:#475467;\">Questions? Contact "
                + esc(gymName) + " at " + how + ".</p>";
    }

    private static String link(String href, String text, String style) {
        return "<a href=\"" + esc(href) + "\" style=\"" + style + "\">" + esc(text) + "</a>";
    }

    /** Black or white, whichever reads better on the colour (WCAG relative luminance). */
    static String onColor(String hex) {
        try {
            int rgb = Integer.parseInt(hex.substring(1), 16);
            double l = 0.2126 * channel(rgb >> 16) + 0.7152 * channel(rgb >> 8) + 0.0722 * channel(rgb);
            return (l + 0.05) / 0.05 > 1.05 / (l + 0.05) ? "#101828" : "#FFFFFF";
        } catch (RuntimeException e) {
            return "#FFFFFF";
        }
    }

    private static double channel(int value) {
        double c = (value & 0xFF) / 255.0;
        return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    // ---- helpers ----

    /** 15 characters in groups of five, such as {@code k7mpq-x4r9t-czw2h}. */
    String newTemporaryPassword() {
        StringBuilder password = new StringBuilder(17);
        for (int i = 0; i < 15; i++) {
            if (i > 0 && i % 5 == 0) {
                password.append('-');
            }
            password.append(PASSWORD_ALPHABET[random.nextInt(PASSWORD_ALPHABET.length)]);
        }
        return password.toString();
    }

    private String gymName(UUID gymId) {
        if (gymId == null) {
            return null;
        }
        try {
            return gymDirectory.getGymSummary(gymId).name();
        } catch (RuntimeException e) {
            log.debug("Gym {} not found for member login details", gymId);
            return null;
        }
    }

    private static String displayName(User user) {
        return firstText(user.getFirstName(), "This member");
    }

    private static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    static String httpsOrNull(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(url.strip());
            return "https".equals(uri.getScheme() == null ? null : uri.getScheme().toLowerCase(Locale.ROOT))
                    && uri.getHost() != null ? uri.toString() : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String firstText(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.strip();
            }
        }
        return null;
    }

    /** Escapes text and attribute values for the HTML blocks (no web-layer dependency here). */
    static String esc(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(value.length() + 16);
        for (char c : value.toCharArray()) {
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&#39;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }
}
