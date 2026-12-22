package com.gymmate.unit.payment.application;

import com.gymmate.billing.internal.application.PaymentNotificationService;
import com.gymmate.billing.internal.application.port.GymPaymentAccountPort;
import com.gymmate.billing.internal.application.port.OrganisationBillingInfoProvider;
import com.gymmate.billing.internal.domain.GymPaymentAccount;
import com.gymmate.configuration.api.MessageTemplateConfigApi;
import com.gymmate.configuration.api.dto.RenderedEmail;
import com.gymmate.identity.api.IdentityApi;
import com.gymmate.notification.api.EmailApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("PaymentNotificationService Unit Tests")
class PaymentNotificationServiceTest {

    @Mock
    private EmailApi emailService;
    @Mock
    private GymPaymentAccountPort gymAccounts;
    @Mock
    private OrganisationBillingInfoProvider organisationBillingInfoProvider;
    @Mock
    private IdentityApi identityApi;
    @Mock
    private MessageTemplateConfigApi messageTemplateConfigApi;

    private PaymentNotificationService service;

    @BeforeEach
    void setUp() {
        service = new PaymentNotificationService(
                emailService,
                gymAccounts,
                organisationBillingInfoProvider,
                identityApi,
                messageTemplateConfigApi);
        ReflectionTestUtils.setField(service, "frontendUrl", "https://app.gymmatehub.com");
    }

    @Test
    @DisplayName("delegates billing emails through EmailApi")
    void sendTrialStartedEmail_delegatesToEmailApi() {
        UUID gymId = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        when(gymAccounts.findById(gymId)).thenReturn(Optional.of(
                GymPaymentAccount.builder()
                        .id(gymId)
                        .organisationId(orgId)
                        .name("Pulse Fitness")
                        .contactEmail("owner@pulse.fit")
                        .build()));
        when(messageTemplateConfigApi.renderEmail(eq("EMAIL_BILLING_TRIAL_STARTED"), eq(orgId), any()))
                .thenReturn(new RenderedEmail(
                        "EMAIL_BILLING_TRIAL_STARTED",
                        "Welcome to GymMateHub!",
                        "<p>Trial started</p>",
                        null,
                        true,
                        true));

        service.sendTrialStartedEmail(gymId, "Pro", LocalDateTime.of(2026, 12, 31, 0, 0));

        verify(emailService).sendHtmlEmail(
                "owner@pulse.fit",
                "Welcome to GymMateHub!",
                "<p>Trial started</p>");
    }
}
