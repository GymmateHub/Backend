package com.gymmate.directory;

import com.gymmate.identity.api.IdentityApi;
import com.gymmate.membership.api.MembershipApi;
import com.gymmate.organisation.api.OrganisationApi;
import com.gymmate.scheduling.api.ClassesFacade;
import com.gymmate.support.ModuleIntegrationTest;
import com.gymmate.whitelabel.api.WhitelabelApi;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.test.ApplicationModuleTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Boots the directory module on its own, with mocks of the public APIs it composes. */
@ApplicationModuleTest
class DirectoryModuleTest extends ModuleIntegrationTest {

    @MockitoBean OrganisationApi organisationApi;
    @MockitoBean WhitelabelApi whitelabelApi;
    @MockitoBean ClassesFacade classesFacade;
    @MockitoBean MembershipApi membershipApi;
    @MockitoBean IdentityApi identityApi;

    @Test
    void bootstrapsInIsolation() {
    }
}
