package com.skyrocket.core.portal;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.policy.AnnulmentReason;
import com.skyrocket.core.policy.DuplicateDocument;
import com.skyrocket.core.policy.DuplicateReason;
import com.skyrocket.core.policy.Policy;
import com.skyrocket.core.policy.PolicyLifecycle;
import com.skyrocket.core.policy.PolicyReceivables;
import com.skyrocket.core.policy.PolicyService;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteFixtures;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import com.skyrocket.core.support.TestUsers;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Contrats du client dans l'espace client (§5.12) : ses contrats et seulement les siens (fiches dont le téléphone
 * vérifié est le téléphone principal), sans aucun rôle du back-office ; attestation, documents, quittances et paiements ;
 * 404 pour le contrat d'un autre client, un document d'un autre contrat ou un autre locataire.
 */
class PortalApiTest extends IntegrationTest {

    static final String PLATE = "RC-4521-AB";

    @Autowired
    MockMvc mvc;

    @Autowired
    QuoteService quotes;

    @Autowired
    PaymentService payments;

    @Autowired
    CashDesk desk;

    @Autowired
    PolicyService policies;

    @Autowired
    MemoryMessageBox box;

    @Autowired
    PortalTokens tokens;

    @Autowired
    PolicyLifecycle lifecycle;

    @Autowired
    PolicyReceivables receivables;

    BillingFixtures fixtures;
    Policy policy;

    @BeforeEach
    void issued() {
        fixtures = BillingFixtures.withQuestionnaire(quotes, box, PLATE);
        policy = issue();
    }

    /** Contrat émis pour Mamadou Diallo, payé en espèces. */
    Policy issue() {
        Quote ready = fixtures.ready();
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY));
    }

    /** Autre fiche du locataire, avec ce téléphone principal ; le contrat donné lui est rattaché. */
    UUID otherParty(String phone, Policy owned) {
        UUID party = QuoteFixtures.party(fixtures.tenant, "Aissatou", "Barry");
        QuoteFixtures.phone(fixtures.tenant, party, phone, true, false);
        if (owned != null) {
            OwnerDatabase.execute("update policy.policy set party_id = '%s', party_name = 'Aissatou BARRY' where id = '%s'"
                    .formatted(party, owned.id()));
        }
        return party;
    }

    MockHttpServletRequestBuilder as(String phone, MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Bearer " + tokens.issue(fixtures.tenant, phone).value());
    }

    /** Numéro guinéen tiré au hasard (sept chiffres) : System.nanoTime() n'a pas toujours assez de chiffres. */
    static String otherPhone() {
        return "+22462" + "%07d".formatted(ThreadLocalRandom.current().nextInt(10_000_000));
    }

    @Test
    void le_client_liste_ses_contrats_et_seulement_les_siens() throws Exception {
        String barry = otherPhone();
        Policy other = issue();
        otherParty(barry, other);

        mvc.perform(as(fixtures.phone, get("/api/v1/portal/policies")))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].id").value(policy.id().toString()))
                .andExpect(jsonPath("$.items[0].number").value(policy.number()))
                .andExpect(jsonPath("$.items[0].product").value("Auto Particulier Guinée"))
                .andExpect(jsonPath("$.items[0].status").value("IN_FORCE"))
                .andExpect(jsonPath("$.items[0].holder").value("Mamadou DIALLO"))
                .andExpect(jsonPath("$.items[0].plate").value(PLATE))
                .andExpect(jsonPath("$.items[0].totalPremium").value(policy.total().toPlainString()))
                .andExpect(jsonPath("$.items[0].currency").value("GNF"))
                .andExpect(jsonPath("$.items[0].attestation.number").value(matchesPattern("^ATT-\\d{4}-\\d{6}$")))
                .andExpect(jsonPath("$.items[0].attestation.status").value("NOT_YET_VALID"))
                .andExpect(jsonPath("$.items[0]._links.self.href").value("/api/v1/portal/policies/" + policy.id()));
        mvc.perform(as(barry, get("/api/v1/portal/policies")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].id").value(other.id().toString()))
                .andExpect(jsonPath("$.items[0].holder").value("Aissatou BARRY"));
    }

    @Test
    void un_role_du_back_office_n_est_pas_requis_ni_accorde() throws Exception {
        String token = tokens.issue(fixtures.tenant, fixtures.phone).value();
        String payload = new String(java.util.Base64.getUrlDecoder().decode(token.split("\\.")[1]));

        assertThat(payload).doesNotContain("realm_access").doesNotContain("roles").doesNotContain("scope");
        mvc.perform(get("/api/v1/portal/policies").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/policies").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/policies").with(TestUsers.user("sans-role", fixtures.tenant, "NONE")))
                .andExpect(status().isForbidden());
    }

    @Test
    void deux_fiches_au_meme_numero_voient_leurs_contrats() throws Exception {
        Policy second = issue();
        otherParty(fixtures.phone, second);

        mvc.perform(as(fixtures.phone, get("/api/v1/portal/policies")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id", containsInAnyOrder(policy.id().toString(), second.id().toString())));
        mvc.perform(as(fixtures.phone, get("/api/v1/portal/me")))
                .andExpect(jsonPath("$.parties", hasSize(2)));
    }

    @Test
    void le_detail_porte_attestation_documents_quittances_et_paiements() throws Exception {
        mvc.perform(as(fixtures.phone, get("/api/v1/portal/policies/{id}", policy.id())))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.number").value(policy.number()))
                .andExpect(jsonPath("$.plan").value("TIERS"))
                .andExpect(jsonPath("$.attestation.number").value(matchesPattern("^ATT-\\d{4}-\\d{6}$")))
                .andExpect(jsonPath("$.attestation.status").value("NOT_YET_VALID"))
                .andExpect(jsonPath("$.attestation.verificationUrl")
                        .value(matchesPattern("^.+/verify/attestations/[0-9a-f-]{36}\\?s=.+$")))
                .andExpect(jsonPath("$.documents", hasSize(3)))
                .andExpect(jsonPath("$.documents[*].kind",
                        containsInAnyOrder("POLICY_SCHEDULE", "INVOICE", "ATTESTATION")))
                .andExpect(jsonPath("$.documents[0].mediaType").value("application/pdf"))
                .andExpect(jsonPath("$.documents[0].size").isNumber())
                .andExpect(jsonPath("$.documents[0].href").value(
                        matchesPattern("^/api/v1/portal/policies/" + policy.id() + "/documents/[0-9a-f-]{36}$")))
                .andExpect(jsonPath("$.invoices", hasSize(1)))
                .andExpect(jsonPath("$.invoices[0].number").value(matchesPattern("^QUI-\\d{4}-\\d{6}$")))
                .andExpect(jsonPath("$.invoices[0].status").value("PAID"))
                .andExpect(jsonPath("$.invoices[0].total").value(policy.total().toPlainString()))
                .andExpect(jsonPath("$.invoices[0].paidAt").exists())
                .andExpect(jsonPath("$.payments", hasSize(1)))
                .andExpect(jsonPath("$.payments[0].reference").value(matchesPattern("^PAI-.+")))
                .andExpect(jsonPath("$.payments[0].method").value("CASH"))
                .andExpect(jsonPath("$.payments[0].amount").value(policy.total().toPlainString()))
                .andExpect(jsonPath("$.payments[0].confirmedAt").exists());
    }

    @Test
    void les_echeances_d_un_contrat_trimestriel_portent_leur_date_et_leur_retard() throws Exception {
        fixtures = BillingFixtures.withInstalments(quotes, box, "TRIMESTRIEL");
        Policy quarterly = issue();

        mvc.perform(as(fixtures.phone, get("/api/v1/portal/policies/{id}", quarterly.id())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.invoices", hasSize(4)))
                .andExpect(jsonPath("$.invoices[0].kind").value("PREMIUM"))
                .andExpect(jsonPath("$.invoices[0].instalment").value(1))
                .andExpect(jsonPath("$.invoices[0].instalments").value(4))
                .andExpect(jsonPath("$.invoices[0].status").value("PAID"))
                .andExpect(jsonPath("$.invoices[0].overdue").value(false))
                .andExpect(jsonPath("$.invoices[1].instalment").value(2))
                .andExpect(jsonPath("$.invoices[1].status").value("ISSUED"))
                .andExpect(jsonPath("$.invoices[1].dueDate").value(matchesPattern("^\\d{4}-\\d{2}-\\d{2}$")))
                .andExpect(jsonPath("$.invoices[1].overdue").value(false))
                .andExpect(jsonPath("$.invoices[1].paidAt").doesNotExist());
    }

    @Test
    void le_client_voit_la_date_de_suspension_prevue() throws Exception {
        fixtures = BillingFixtures.withInstalments(quotes, box, "TRIMESTRIEL");
        Policy quarterly = issue();
        Invoice second = fixtures.as(() -> policies.invoices(AGENT, quarterly.id())).get(1);
        LocalDate notice = second.dueDate().plusDays(10);
        fixtures.as(() -> receivables.dun(second.id(), notice));

        mvc.perform(as(fixtures.phone, get("/api/v1/portal/policies/{id}", quarterly.id())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.invoices[1].formalNoticeOn").value(notice.toString()))
                .andExpect(jsonPath("$.invoices[1].suspensionOn").value(notice.plusDays(30).toString()))
                .andExpect(jsonPath("$.invoices[2].formalNoticeOn").doesNotExist())
                .andExpect(jsonPath("$.invoices[2].suspensionOn").doesNotExist())
                .andExpect(jsonPath("$.documents[?(@.kind == 'FORMAL_NOTICE')].title", hasItem("Mise en demeure")));
    }

    @Test
    void le_client_voit_son_contrat_annule_et_ses_duplicatas() throws Exception {
        fixtures.as(() -> lifecycle.duplicate(AGENT, policy.id(), DuplicateDocument.POLICY_SCHEDULE,
                DuplicateReason.LOST, null));
        fixtures.as(() -> lifecycle.annul(AGENT, policy.id(), ANY, AnnulmentReason.ISSUANCE_ERROR, null));

        mvc.perform(as(fixtures.phone, get("/api/v1/portal/policies/{id}", policy.id())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("VOID"))
                .andExpect(jsonPath("$.attestation.status").value("REVOKED"))
                .andExpect(jsonPath("$.documents[3].kind").value("POLICY_SCHEDULE_DUPLICATE"))
                .andExpect(jsonPath("$.documents[3].title").value("Conditions particulières (duplicata)"))
                .andExpect(jsonPath("$.documents[4].kind").value("ENDORSEMENT"))
                .andExpect(jsonPath("$.documents[4].title").value("Avenant"));
    }

    @Test
    void le_document_se_telecharge_en_pdf() throws Exception {
        String detail = mvc.perform(as(fixtures.phone, get("/api/v1/portal/policies/{id}", policy.id())))
                .andReturn().getResponse().getContentAsString();
        String href = JsonPath.read(detail, "$.documents[0].href");

        byte[] pdf = mvc.perform(as(fixtures.phone, get(href)))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/pdf"))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(header().string("Content-Disposition", containsString(".pdf")))
                .andReturn().getResponse().getContentAsByteArray();

        assertThat(new String(pdf, 0, 5)).isEqualTo("%PDF-");
    }

    @Test
    void le_contrat_d_un_autre_client_donne_404() throws Exception {
        String barry = otherPhone();
        otherParty(barry, null);
        String detail = mvc.perform(as(fixtures.phone, get("/api/v1/portal/policies/{id}", policy.id())))
                .andReturn().getResponse().getContentAsString();
        String href = JsonPath.read(detail, "$.documents[0].href");

        mvc.perform(as(barry, get("/api/v1/portal/policies/{id}", policy.id())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        mvc.perform(as(barry, get(href))).andExpect(status().isNotFound());
        mvc.perform(as(barry, get("/api/v1/portal/policies"))).andExpect(jsonPath("$.items", hasSize(0)));
        mvc.perform(as(fixtures.phone, get("/api/v1/portal/policies/{id}", UUID.randomUUID())))
                .andExpect(status().isNotFound());
    }

    @Test
    void un_document_d_un_autre_contrat_donne_404() throws Exception {
        Policy second = issue();
        String detail = mvc.perform(as(fixtures.phone, get("/api/v1/portal/policies/{id}", second.id())))
                .andReturn().getResponse().getContentAsString();
        String documentId = JsonPath.read(detail, "$.documents[0].id");

        mvc.perform(as(fixtures.phone,
                        get("/api/v1/portal/policies/{id}/documents/{documentId}", policy.id(), documentId)))
                .andExpect(status().isNotFound());
    }

    @Test
    void le_contrat_d_un_autre_locataire_donne_404() throws Exception {
        UUID other = QuoteFixtures.tenant();
        String foreign = tokens.issue(other, fixtures.phone).value();

        mvc.perform(get("/api/v1/portal/policies/{id}", policy.id()).header("Authorization", "Bearer " + foreign))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/portal/policies").header("Authorization", "Bearer " + foreign))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(0)));
    }
}
