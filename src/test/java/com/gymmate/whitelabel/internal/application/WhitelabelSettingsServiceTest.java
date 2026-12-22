package com.gymmate.whitelabel.internal.application;

import com.gymmate.whitelabel.internal.application.dto.BrandResponse;
import com.gymmate.whitelabel.internal.application.port.TenantMailSenders;
import com.gymmate.whitelabel.internal.application.dto.WhitelabelSettingsRequest;
import com.gymmate.whitelabel.internal.application.dto.WhitelabelSettingsResponse;
import com.gymmate.whitelabel.internal.domain.SmtpSecurity;
import com.gymmate.whitelabel.internal.domain.WhitelabelSettings;
import com.gymmate.whitelabel.internal.application.port.WhitelabelSettingsRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WhitelabelSettingsServiceTest {

    @Mock
    private WhitelabelSettingsRepository settingsRepository;

    @Mock
    private WhitelabelEncryptionService encryptionService;

    @Mock
    private TenantMailSenders mailSenderFactory;

    @InjectMocks
    private WhitelabelSettingsService settingsService;

    private UUID organisationId;
    private UUID gymId;

    @BeforeEach
    void setUp() {
        organisationId = UUID.randomUUID();
        gymId = UUID.randomUUID();
    }

    @Test
    void testSaveOrganisationSettingsEncryptsPassword() {
        WhitelabelSettingsRequest request = new WhitelabelSettingsRequest(
                null,
                "FitNation",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                true,
                "smtp.fitnation.com",
                587,
                "admin@fitnation.com",
                "SecretPass123!",
                SmtpSecurity.STARTTLS,
                null,
                null,
                false,
                null,
                null,
                null,
                null,
                null,
                false,
                null,
                null,
                null,
                null,
                null);

        when(settingsRepository.findByOrganisationIdAndGymIdIsNull(organisationId))
                .thenReturn(Optional.empty());
        when(encryptionService.encrypt("SecretPass123!"))
                .thenReturn("ENCRYPTED_PASS");
        when(settingsRepository.save(any(WhitelabelSettings.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        WhitelabelSettingsResponse response = settingsService.saveOrganisationSettings(organisationId, request);

        assertNotNull(response);
        assertEquals("FitNation", response.brandName());
        assertTrue(response.smtpEnabled());
        assertEquals("smtp.fitnation.com", response.smtpHost());
        assertEquals("••••••••", response.smtpPasswordMasked());

        verify(encryptionService).encrypt("SecretPass123!");
        verify(mailSenderFactory).evictCache(organisationId, null);
    }

    @Test
    void testGetWhitelabelSettingsFallbackToOrg() {
        WhitelabelSettings orgSettings = WhitelabelSettings.builder()
                .brandName("OrgLevelBrand")
                .build();
        orgSettings.setOrganisationId(organisationId);

        when(settingsRepository.findByOrganisationIdAndGymId(organisationId, gymId))
                .thenReturn(Optional.empty());
        when(settingsRepository.findByOrganisationIdAndGymIdIsNull(organisationId))
                .thenReturn(Optional.of(orgSettings));

        Optional<WhitelabelSettings> resolved = settingsService.getWhitelabelSettings(organisationId, gymId);

        assertTrue(resolved.isPresent());
        assertEquals("OrgLevelBrand", resolved.get().getBrandName());
    }

    // ---- getBrand: what members see ----

    @Test
    void brandResolvesEachFieldFromTheGymThenTheOrganisation() {
        WhitelabelSettings org = brand(null, "Acme Fitness", "https://cdn.test/acme.png", "#abc", "112233",
                "hello@acme.test", "+2341000");
        // The gym record exists but only sets some fields; blank counts as unset.
        WhitelabelSettings gym = brand(gymId, "Acme Lekki", null, "#ff5500", "   ", "", "+2342000");
        when(settingsRepository.findByOrganisationIdAndGymIdIsNull(organisationId)).thenReturn(Optional.of(org));
        when(settingsRepository.findByOrganisationIdAndGymId(organisationId, gymId)).thenReturn(Optional.of(gym));

        BrandResponse brand = settingsService.getBrand(organisationId, gymId);

        assertEquals(new BrandResponse("Acme Lekki", "https://cdn.test/acme.png", "#FF5500", "#112233",
                "hello@acme.test", "+2342000"), brand);
    }

    @Test
    void brandUsesTheGymAloneWhenTheOrganisationHasNoSettings() {
        WhitelabelSettings gym = brand(gymId, "Acme Lekki", null, "0a0b0c", null, null, null);
        when(settingsRepository.findByOrganisationIdAndGymIdIsNull(organisationId)).thenReturn(Optional.empty());
        when(settingsRepository.findByOrganisationIdAndGymId(organisationId, gymId)).thenReturn(Optional.of(gym));

        assertEquals(new BrandResponse("Acme Lekki", null, "#0A0B0C", null, null, null),
                settingsService.getBrand(organisationId, gymId));
    }

    @Test
    void brandWithoutAGymUsesTheOrganisationOnly() {
        WhitelabelSettings org = brand(null, "Acme Fitness", null, null, null, null, null);
        when(settingsRepository.findByOrganisationIdAndGymIdIsNull(organisationId)).thenReturn(Optional.of(org));

        assertEquals("Acme Fitness", settingsService.getBrand(organisationId, null).brandName());
        verify(settingsRepository, never()).findByOrganisationIdAndGymId(any(), any());
    }

    @Test
    void brandWithNothingConfiguredIsAllNulls() {
        when(settingsRepository.findByOrganisationIdAndGymIdIsNull(organisationId)).thenReturn(Optional.empty());
        when(settingsRepository.findByOrganisationIdAndGymId(organisationId, gymId)).thenReturn(Optional.empty());

        assertEquals(new BrandResponse(null, null, null, null, null, null),
                settingsService.getBrand(organisationId, gymId));
    }

    @Test
    void brandReturnsJunkColoursAsNull() {
        WhitelabelSettings org = brand(null, "Acme Fitness", null, "red", "#12345", null, null);
        when(settingsRepository.findByOrganisationIdAndGymIdIsNull(organisationId)).thenReturn(Optional.of(org));
        when(settingsRepository.findByOrganisationIdAndGymId(organisationId, gymId)).thenReturn(Optional.empty());

        BrandResponse brand = settingsService.getBrand(organisationId, gymId);

        assertNull(brand.primaryColor());
        assertNull(brand.secondaryColor());
        assertEquals("Acme Fitness", brand.brandName());
    }

    @Test
    void brandOnlyLooksUpTheGymInsideTheCallersOrganisation() {
        UUID foreignGymId = UUID.randomUUID();
        WhitelabelSettings org = brand(null, "Acme Fitness", null, null, null, null, null);
        when(settingsRepository.findByOrganisationIdAndGymIdIsNull(organisationId)).thenReturn(Optional.of(org));
        when(settingsRepository.findByOrganisationIdAndGymId(organisationId, foreignGymId)).thenReturn(Optional.empty());

        assertEquals("Acme Fitness", settingsService.getBrand(organisationId, foreignGymId).brandName());
        verify(settingsRepository, never()).findByGymId(any());
    }

    private WhitelabelSettings brand(UUID gym, String brandName, String logoUrl, String primaryColor,
                                     String secondaryColor, String supportEmail, String supportPhone) {
        WhitelabelSettings settings = WhitelabelSettings.builder()
                .gymId(gym)
                .brandName(brandName)
                .logoUrl(logoUrl)
                .primaryColor(primaryColor)
                .secondaryColor(secondaryColor)
                .supportEmail(supportEmail)
                .supportPhone(supportPhone)
                .smtpEnabled(true)
                .smtpPasswordEncrypted("ENC")
                .build();
        settings.setOrganisationId(organisationId);
        return settings;
    }
}
