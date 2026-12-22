package com.gymmate.whitelabel.internal.infrastructure.web;

import com.gymmate.shared.dto.ApiResponse;
import com.gymmate.shared.exception.DomainException;
import com.gymmate.shared.multitenancy.TenantContext;
import com.gymmate.shared.security.TenantAwareUserDetails;
import com.gymmate.whitelabel.internal.application.WhitelabelSettingsService;
import com.gymmate.whitelabel.internal.application.dto.BrandResponse;
import com.gymmate.whitelabel.internal.infrastructure.integration.DynamicMailSenderFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** GET /api/whitelabel/brand takes the organisation and gym from the tenant context only. */
@ExtendWith(MockitoExtension.class)
class WhitelabelControllerBrandTest {

    @Mock
    private WhitelabelSettingsService settingsService;

    @Mock
    private DynamicMailSenderFactory mailSenderFactory;

    @InjectMocks
    private WhitelabelController controller;

    private final UUID organisationId = UUID.randomUUID();
    private final UUID gymId = UUID.randomUUID();

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    void readsTheBrandOfTheCurrentOrganisationAndGym() {
        TenantContext.setCurrentTenantId(organisationId);
        TenantContext.setCurrentGymId(gymId);
        BrandResponse brand = new BrandResponse("Acme", null, "#AABBCC", null, null, null);
        when(settingsService.getBrand(organisationId, gymId)).thenReturn(brand);

        ResponseEntity<ApiResponse<BrandResponse>> response = controller.getMyBrand(null);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody().getData()).isEqualTo(brand);
    }

    @Test
    void withoutAGymContextAsksForTheOrganisationBrand() {
        TenantContext.setCurrentTenantId(organisationId);
        when(settingsService.getBrand(organisationId, null)).thenReturn(BrandResponse.empty());

        assertThat(controller.getMyBrand(null).getBody().getData()).isEqualTo(BrandResponse.empty());
    }

    @Test
    void withoutAnOrganisationContextIsRejected() {
        assertThatThrownBy(() -> controller.getMyBrand(null)).isInstanceOf(DomainException.class);
        verifyNoInteractions(settingsService);
    }

    @Test
    void anySignedInUserMayCallIt() throws Exception {
        PreAuthorize rule = WhitelabelController.class.getMethod("getMyBrand", TenantAwareUserDetails.class)
                .getAnnotation(PreAuthorize.class);

        assertThat(rule.value()).isEqualTo("isAuthenticated()");
    }
}
