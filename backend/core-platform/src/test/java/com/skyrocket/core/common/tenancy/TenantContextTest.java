package com.skyrocket.core.common.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TenantContextTest {

    private static final UUID TENANT_A = UUID.fromString("0193f6d0-0000-7000-8000-00000000000a");
    private static final UUID TENANT_B = UUID.fromString("0193f6d0-0000-7000-8000-00000000000b");

    @Test
    void aucun_locataire_par_defaut() {
        assertThat(TenantContext.current()).isEmpty();
        assertThatThrownBy(TenantContext::require)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.TENANT_CONTEXT_MISSING));
    }

    @Test
    void le_locataire_est_visible_dans_sa_portee_puis_retire() {
        try (var scope = TenantContext.open(TENANT_A)) {
            assertThat(TenantContext.current()).contains(TENANT_A);
            assertThat(TenantContext.require()).isEqualTo(TENANT_A);
        }
        assertThat(TenantContext.current()).isEmpty();
    }

    @Test
    void une_portee_imbriquee_restaure_le_locataire_precedent() {
        try (var outer = TenantContext.open(TENANT_A)) {
            try (var inner = TenantContext.open(TENANT_B)) {
                assertThat(TenantContext.current()).contains(TENANT_B);
            }
            assertThat(TenantContext.current()).contains(TENANT_A);
        }
    }

    @Test
    void execute_un_traitement_pour_un_locataire() {
        UUID seen = TenantContext.callAs(TENANT_B, TenantContext::require);

        assertThat(seen).isEqualTo(TENANT_B);
        assertThat(TenantContext.current()).isEmpty();
    }
}
