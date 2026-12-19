package com.skyrocket.core.audit;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.support.IntegrationTest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

class AuditApiTest extends IntegrationTest {

    static final String VERIFICATION = "/api/v1/audit/verification";

    @Autowired
    MockMvc mvc;

    @Autowired
    AuditTrail trail;

    @Autowired
    TransactionTemplate transactions;

    static JwtRequestPostProcessor userOf(UUID tenant, String role) {
        return jwt().jwt(token -> token.claim("tenant_id", tenant.toString())
                .claim("realm_access", Map.of("roles", List.of(role))));
    }

    @Test
    void l_administrateur_du_locataire_verifie_la_chaine() throws Exception {
        UUID tenant = AuditTrailTest.newTenant();
        TenantContext.callAs(tenant, () -> transactions.execute(status -> trail.record(new AuditRecord(
                "product.created",
                "PRODUCT",
                UUID.randomUUID(),
                "AUTO-PART-GN",
                new Actor("sub-dt", "dt", Set.of("PRODUCT_DESIGNER")),
                Map.of()))));

        mvc.perform(get(VERIFICATION).with(userOf(tenant, "TENANT_ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.entriesChecked").value(1))
                .andExpect(jsonPath("$.firstInvalidSequence").value((Object) null));
    }

    @Test
    void les_autres_roles_ne_verifient_pas() throws Exception {
        mvc.perform(get(VERIFICATION).with(userOf(AuditTrailTest.newTenant(), "PRODUCT_DESIGNER")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void sans_jeton_la_verification_est_refusee() throws Exception {
        mvc.perform(get(VERIFICATION)).andExpect(status().isUnauthorized());
    }
}
