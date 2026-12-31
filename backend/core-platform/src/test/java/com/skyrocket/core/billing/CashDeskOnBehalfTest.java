package com.skyrocket.core.billing;

import static com.skyrocket.core.billing.BillingFixtures.ADMIN;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static com.skyrocket.core.common.tenancy.TenantContext.callAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.org.AdminCodeService;
import com.skyrocket.core.org.OnBehalfRequest;
import com.skyrocket.core.quote.QuoteFixtures;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Caisse d'un caissier administrateur approuvée au nom d'un autre administrateur (ADR-0049). */
class CashDeskOnBehalfTest extends IntegrationTest {

    static final Actor ADMIN2 = new Actor("sub-adm2", "adm2", Set.of("TENANT_ADMIN"));
    static final String REASON = "Seul administrateur à l'agence ce soir";
    static final OnBehalfRequest ON_BEHALF = new OnBehalfRequest(REASON, "48213907");

    @Autowired
    CashDesk desk;

    @Autowired
    AdminCodeService codes;

    UUID tenant;

    @BeforeEach
    void tenant() {
        tenant = QuoteFixtures.tenant();
        callAs(tenant, () -> codes.define(ADMIN, "48213907", null));
    }

    private BusinessException refusal(Supplier<?> action) {
        Throwable thrown = catchThrowable(() -> callAs(tenant, action));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }

    private List<String> tasks() {
        return QuoteFixtures.tasks(tenant).stream()
                .filter(task -> !task.endsWith("/administration/utilisateurs"))
                .map(task -> String.join(" ", Arrays.asList(task.split(" ")).subList(0, 4)))
                .toList();
    }

    @Test
    void le_caissier_administrateur_approuve_sa_caisse_au_nom_d_un_autre() {
        CashSession opened = callAs(tenant, () -> desk.open(ADMIN, new BigDecimal("50000")));
        CashSession closed = callAs(tenant, () -> desk.close(ADMIN, opened.id(), new BigDecimal("50000"), null, null,
                ANY));

        assertThat(desk.allowedActions(ADMIN, closed)).containsExactly("approveOnBehalf");
        assertThat(desk.allowedActions(ADMIN2, closed)).containsExactly("approve");

        CashSession approved = callAs(tenant, () -> desk.approve(ADMIN, closed.id(), "Écart nul.", ON_BEHALF, ANY));

        assertThat(approved.status()).isEqualTo(CashSessionStatus.APPROVED);
        assertThat(approved.approvedBy()).isEqualTo("adm");
        assertThat(approved.approvalComment()).isEqualTo("Écart nul.");
        assertThat(approved.onBehalfReason()).isEqualTo(REASON);
        assertThat(desk.allowedActions(ADMIN, approved)).isEmpty();
        assertThat(OwnerDatabase.queryForString("select details::text from audit.entry where tenant_id = '" + tenant
                        + "' and action = 'cash.approved'"))
                .contains("\"comment\": \"Écart nul.\"", "\"onBehalfOf\": \"TENANT_ADMIN\"", "\"fourEyesLifted\": true",
                        "\"onBehalfReason\": \"" + REASON + "\"")
                .doesNotContain("48213907");
        assertThat(tasks()).containsExactly(
                "CASH_CLOSING COMPLETED APPROVED_ON_BEHALF TENANT_ADMIN",
                "INFORMATION_NOTICE OPEN - TENANT_ADMIN");
    }

    @Test
    void une_caisse_ouverte_ne_s_approuve_pas_meme_au_nom_de() {
        CashSession opened = callAs(tenant, () -> desk.open(ADMIN, new BigDecimal("50000")));

        assertThat(refusal(() -> desk.approve(ADMIN, opened.id(), null, ON_BEHALF, ANY)).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
    }
}
