package com.skyrocket.core.quote;

import static com.skyrocket.core.common.tenancy.TenantContext.callAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.evidence.EvidenceFile;
import com.skyrocket.core.evidence.EvidenceStep;
import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.core.org.AdminCodeService;
import com.skyrocket.core.org.OnBehalfRequest;
import com.skyrocket.core.product.studio.PublishedProducts;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongConsumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Acceptation du devis au nom du client par un administrateur (ADR-0049) : preuve, audit et message au client. */
class QuoteAcceptanceOnBehalfTest extends IntegrationTest {

    static final Actor AGENT = new Actor("sub-agent", "agent", Set.of("UNDERWRITER"));
    static final Actor ADMIN = new Actor("sub-awa", "awa", Set.of("TENANT_ADMIN"));
    static final LongConsumer ANY = version -> {};
    static final ClientContext CONTEXT = new ClientContext("203.0.113.7", "Mozilla/5.0 (Linux; Android 14)");
    static final String ADMIN_CODE = "48213907";
    static final String REASON = "Client en zone sans réseau, accord donné au guichet";

    @Autowired
    QuoteService service;

    @Autowired
    AdminCodeService codes;

    UUID tenant;
    UUID diallo;
    String phone;

    @BeforeEach
    void issuedQuoteClient() {
        tenant = QuoteFixtures.tenant();
        diallo = QuoteFixtures.party(tenant, "Mamadou", "Diallo");
        phone = "+22462" + String.valueOf(System.nanoTime()).substring(4, 11);
        QuoteFixtures.phone(tenant, diallo, phone, true, false);
        as(() -> codes.define(ADMIN, ADMIN_CODE, null));
    }

    private <T> T as(Supplier<T> work) {
        return callAs(tenant, work);
    }

    private Quote issued(UUID party) {
        Quote created = as(() -> service.create(AGENT, new QuoteInput(party, PublishedProducts.AUTO,
                PublishedProducts.AUTO_VERSION, "TIERS", List.of(), QuoteFixtures.tiersConakry(),
                LocalDate.now(ZoneOffset.UTC).plusDays(10))));
        as(() -> service.price(AGENT, created.id(), ANY));
        return as(() -> service.issue(AGENT, created.id(), ANY));
    }

    private Quote acceptOnBehalf(Quote quote) {
        return as(() -> service.acceptOnBehalf(ADMIN, quote.id(), new OnBehalfRequest(REASON, ADMIN_CODE), CONTEXT,
                ANY));
    }

    private static List<String> ownerText(String sql) {
        List<String> rows = new ArrayList<>();
        try (Connection owner = OwnerDatabase.connect(); ResultSet rs = owner.createStatement().executeQuery(sql)) {
            while (rs.next()) {
                rows.add(rs.getString(1));
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        return rows;
    }

    private String acceptedAudit() {
        return OwnerDatabase.queryForString("select details::text from audit.entry where tenant_id = '" + tenant
                + "' and action = 'quote.accepted'");
    }

    private List<String> sent(String template) {
        return ownerText("select text from messaging.message where tenant_id = '" + tenant + "' and template = '"
                + template + "' order by created_at");
    }

    @Test
    void l_administrateur_accepte_au_nom_du_client_sans_code_envoye() {
        Quote quote = issued(diallo);

        Quote accepted = acceptOnBehalf(quote);

        assertThat(accepted.status()).isEqualTo(QuoteStatus.ACCEPTED);
        assertThat(accepted.acceptance().onBehalfReason()).isEqualTo(REASON);
        assertThat(accepted.acceptance().channel()).isNull();
        assertThat(accepted.acceptance().acceptedBy()).isEqualTo("awa");
        assertThat(acceptedAudit()).contains("\"onBehalf\": true").contains("\"onBehalfOf\": \"CLIENT\"")
                .contains("\"clientReachable\": true").contains(REASON).doesNotContain(ADMIN_CODE);
    }

    @Test
    void le_dossier_de_preuve_dit_que_le_client_n_a_pas_saisi_de_code() {
        Quote quote = issued(diallo);

        acceptOnBehalf(quote);

        EvidenceFile file = as(() -> service.evidence(ADMIN, quote.id()));
        assertThat(file.steps()).extracting(EvidenceStep::step).containsExactly("CONSENT_GIVEN");
        EvidenceStep consent = file.steps().getFirst();
        assertThat(consent.details()).containsEntry("method", "ADMIN_ON_BEHALF").containsEntry("admin", "awa")
                .containsEntry("onBehalfReason", REASON).containsEntry("partyName", "Mamadou DIALLO");
        assertThat(consent.documents()).extracting(document -> document.kind()).contains("QUOTE", "PRODUCT_TERMS");
        assertThat(file.integrity().verified()).isTrue();
        assertThat(ownerText("select documents::text || details::text from evidence.step where tenant_id = '"
                + tenant + "'")).noneMatch(text -> text.contains(ADMIN_CODE));
    }

    @Test
    void un_code_en_attente_est_remplace() {
        Quote quote = issued(diallo);
        as(() -> service.requestAcceptance(AGENT, quote.id(), MessageChannel.SMS, CONTEXT, ANY));

        Quote accepted = acceptOnBehalf(quote);

        assertThat(ownerText("select status from quote.acceptance_code where quote_id = '" + quote.id() + "'"))
                .containsExactly("REPLACED");
        assertThat(as(() -> service.pendingAcceptance(accepted))).isEmpty();
        EvidenceFile file = as(() -> service.evidence(ADMIN, quote.id()));
        assertThat(file.steps()).extracting(EvidenceStep::step)
                .containsExactly("DOCUMENTS_PRESENTED", "CODE_SENT", "CONSENT_GIVEN");
        assertThat(file.steps().getLast().documents()).isEmpty();
    }

    @Test
    void le_client_est_prevenu_sans_le_motif() {
        Quote quote = issued(diallo);

        acceptOnBehalf(quote);

        assertThat(sent("QUOTE_ACCEPTED_ON_BEHALF")).singleElement().satisfies(text -> assertThat(text)
                .contains(quote.reference()).contains("awa").contains("accepté en votre nom")
                .doesNotContain(REASON));
    }

    @Test
    void un_client_sans_canal_est_accepte_et_l_audit_le_note() {
        UUID camara = QuoteFixtures.party(tenant, "Aïssatou", "Camara");
        Quote quote = issued(camara);

        Quote accepted = acceptOnBehalf(quote);

        assertThat(accepted.status()).isEqualTo(QuoteStatus.ACCEPTED);
        assertThat(acceptedAudit()).contains("\"clientReachable\": false");
        assertThat(sent("QUOTE_ACCEPTED_ON_BEHALF")).isEmpty();
    }

    @Test
    void un_devis_expire_ne_s_accepte_pas_au_nom_du_client() {
        Quote quote = issued(diallo);
        OwnerDatabase.execute("update quote.quote set valid_until = current_date - 1 where id = '" + quote.id() + "'");
        Quote expired = as(() -> service.find(ADMIN, quote.id()));

        Throwable thrown = catchThrowable(() -> acceptOnBehalf(quote));

        assertThat(((BusinessException) thrown).code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(as(() -> service.allowedActions(ADMIN, expired))).doesNotContain("acceptOnBehalf");
        assertThat(OwnerDatabase.queryForInt("select failed_attempts from org.admin_validation_code where tenant_id = '"
                + tenant + "'")).isZero();
    }

    @Test
    void un_souscripteur_ne_voit_pas_l_acceptation_au_nom_du_client() {
        Quote quote = issued(diallo);

        assertThat(as(() -> service.allowedActions(AGENT, quote))).doesNotContain("acceptOnBehalf");
        assertThat(as(() -> service.allowedActions(ADMIN, quote))).contains("acceptOnBehalf");
    }
}
