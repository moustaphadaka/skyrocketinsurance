package com.skyrocket.core.policy;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static com.skyrocket.core.support.TestUsers.user;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.InvoiceKind;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Quittances d'un contrat par l'API (contrat {@code policy.yaml}) : lecture, paiement proposé, remboursement. */
class PolicyInvoiceApiTest extends IntegrationTest {

    static final String REFUND_BODY = "{\"method\":\"BANK_TRANSFER\",\"reference\":\"VIR-REMB-0042\"}";

    @Autowired
    MockMvc mvc;

    @Autowired
    PolicyService policies;

    @Autowired
    PolicyLifecycle lifecycle;

    @Autowired
    QuoteService quotes;

    @Autowired
    PaymentService payments;

    @Autowired
    CashDesk desk;

    @Autowired
    MemoryMessageBox box;

    @Autowired
    PolicyReceivables receivables;

    BillingFixtures fixtures;

    JwtRequestPostProcessor agent() {
        return user("agent", fixtures.tenant, "UNDERWRITER");
    }

    JwtRequestPostProcessor broker() {
        return user("courtier", fixtures.tenant, "BROKER");
    }

    JwtRequestPostProcessor admin() {
        return user("adm", fixtures.tenant, "TENANT_ADMIN");
    }

    /** Contrat trimestriel émis dans dix jours, la première échéance payée en espèces. */
    Policy issued() {
        if (fixtures == null) {
            fixtures = BillingFixtures.withInstalments(quotes, box, "TRIMESTRIEL");
        }
        Quote ready = fixtures.ready(LocalDate.now(ZoneOffset.UTC).plusDays(10));
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY));
    }

    List<Invoice> invoicesOf(Policy policy) {
        return fixtures.as(() -> policies.invoices(AGENT, policy.id()));
    }

    static String path(Policy policy, UUID invoiceId) {
        return "/api/v1/policies/" + policy.id() + "/invoices/" + invoiceId;
    }

    static MockHttpServletRequestBuilder refund(Policy policy, UUID invoiceId, String etag) {
        MockHttpServletRequestBuilder request = post(path(policy, invoiceId) + "/refund")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(REFUND_BODY);
        return etag == null ? request : request.header("If-Match", etag);
    }

    @Test
    void la_quittance_dit_ses_relances_et_sa_procedure() throws Exception {
        Policy policy = issued();
        Invoice second = invoicesOf(policy).get(1);
        LocalDate notice = second.dueDate().plusDays(10);
        fixtures.as(() -> receivables.remind(second.id(), second.dueDate().minusDays(30)));
        fixtures.as(() -> receivables.dun(second.id(), notice));

        mvc.perform(get(path(policy, second.id())).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reminders", hasSize(1)))
                .andExpect(jsonPath("$.reminders[0].offsetDays").value(-30))
                .andExpect(jsonPath("$.reminders[0].remindedOn").value(second.dueDate().minusDays(30).toString()))
                .andExpect(jsonPath("$.dunning.stage").value("FORMAL_NOTICE"))
                .andExpect(jsonPath("$.dunning.formalNoticeOn").value(notice.toString()))
                .andExpect(jsonPath("$.dunning.suspensionOn").value(notice.plusDays(30).toString()))
                .andExpect(jsonPath("$.dunning.suspendedOn").doesNotExist())
                .andExpect(jsonPath("$.dunning.cancellationOn").doesNotExist())
                .andExpect(jsonPath("$.dunning.outcome").doesNotExist())
                .andExpect(jsonPath("$._links.formalNotice.href").value(matchesPattern(
                        "^/api/v1/policies/" + policy.id() + "/documents/[0-9a-f-]{36}$")));
        mvc.perform(get("/api/v1/policies/" + policy.id()).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.invoices[1].reminders[0].offsetDays").value(-30))
                .andExpect(jsonPath("$.invoices[1].dunning.stage").value("FORMAL_NOTICE"))
                .andExpect(jsonPath("$.invoices[2].reminders", hasSize(0)))
                .andExpect(jsonPath("$.invoices[2].dunning").doesNotExist());
    }

    @Test
    void l_avis_de_mise_en_demeure_est_un_document_du_contrat() throws Exception {
        Policy policy = issued();
        Invoice second = invoicesOf(policy).get(1);
        fixtures.as(() -> receivables.dun(second.id(), second.dueDate().plusDays(10)));

        String body = mvc.perform(get("/api/v1/policies/" + policy.id()).with(broker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documents[*].kind", hasItem("FORMAL_NOTICE")))
                .andReturn().getResponse().getContentAsString();
        List<String> links = com.jayway.jsonpath.JsonPath.read(body,
                "$.documents[?(@.kind == 'FORMAL_NOTICE')]._links.download.href");

        mvc.perform(get(links.getFirst()).with(broker()))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"));
    }

    @Test
    void une_echeance_emise_se_lit_avec_sa_proposition_et_son_gabarit() throws Exception {
        Policy policy = issued();
        Invoice second = invoicesOf(policy).get(1);
        String path = path(policy, second.id());

        mvc.perform(get(path).with(agent()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"" + second.version() + "\""))
                .andExpect(jsonPath("$.id").value(second.id().toString()))
                .andExpect(jsonPath("$.kind").value("PREMIUM"))
                .andExpect(jsonPath("$.instalment").value(2))
                .andExpect(jsonPath("$.instalments").value(4))
                .andExpect(jsonPath("$.status").value("ISSUED"))
                .andExpect(jsonPath("$.overdue").value(false))
                .andExpect(jsonPath("$.dueDate").value(second.dueDate().toString()))
                .andExpect(jsonPath("$.total.currency").value("GNF"))
                .andExpect(jsonPath("$.paymentReference").doesNotExist())
                .andExpect(jsonPath("$.payments", hasSize(0)))
                .andExpect(jsonPath("$.proposal.instalment").value(2))
                .andExpect(jsonPath("$.proposal.instalments").value(4))
                .andExpect(jsonPath("$.proposal.amount.currency").value("GNF"))
                .andExpect(jsonPath("$.proposal.methods[*].method", hasItem("CASH")))
                .andExpect(jsonPath("$._links.self.href").value(path))
                .andExpect(jsonPath("$._links.policy.href").value("/api/v1/policies/" + policy.id()))
                .andExpect(jsonPath("$._links.document").doesNotExist())
                .andExpect(jsonPath("$._templates.requestPayment.method").value("POST"))
                .andExpect(jsonPath("$._templates.requestPayment.target").value("/api/v1/payment-requests"))
                .andExpect(jsonPath("$._templates.requestPayment.properties[0].name").value("method"))
                .andExpect(jsonPath("$._templates.recordInvoiceRefund").doesNotExist());

        mvc.perform(get(path).with(broker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ISSUED"))
                .andExpect(jsonPath("$.proposal").doesNotExist())
                .andExpect(jsonPath("$._templates").doesNotExist());

        mvc.perform(get("/api/v1/policies/" + policy.id()).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.invoices", hasSize(4)))
                .andExpect(jsonPath("$.invoices[0].kind").value("PREMIUM"))
                .andExpect(jsonPath("$.invoices[0].status").value("PAID"))
                .andExpect(jsonPath("$.invoices[0]._links.document.href").value(
                        matchesPattern("^/api/v1/policies/" + policy.id() + "/documents/[0-9a-f-]{36}$")))
                .andExpect(jsonPath("$.invoices[1].status").value("ISSUED"))
                .andExpect(jsonPath("$.invoices[1].overdue").value(false))
                .andExpect(jsonPath("$.invoices[1].paymentMethod").doesNotExist())
                .andExpect(jsonPath("$.invoices[1]._links.self.href").value(path));

        OwnerDatabase.execute("update billing.invoice set due_date = current_date - 1 where id = '%s'"
                .formatted(second.id()));
        mvc.perform(get(path).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.overdue").value(true));
    }

    @Test
    void une_quittance_d_un_autre_contrat_ou_inconnue_donne_404() throws Exception {
        Policy policy = issued();
        Policy other = issued();
        Invoice second = invoicesOf(policy).get(1);

        mvc.perform(get(path(other, second.id())).with(agent()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        mvc.perform(get(path(policy, UUID.randomUUID())).with(agent()))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/policies/" + UUID.randomUUID() + "/invoices/" + second.id()).with(agent()))
                .andExpect(status().isNotFound());
        mvc.perform(get(path(policy, second.id())).with(user("agent", UUID.randomUUID(), "UNDERWRITER")))
                .andExpect(status().isNotFound());
        mvc.perform(refund(other, second.id(), "\"0\"").with(admin()))
                .andExpect(status().isNotFound());
    }

    @Test
    void le_remboursement_s_enregistre_sous_if_match_par_un_administrateur() throws Exception {
        Policy policy = issued();
        fixtures.as(() -> lifecycle.annul(AGENT, policy.id(), ANY, AnnulmentReason.ISSUANCE_ERROR, null));
        Invoice due = invoicesOf(policy).stream()
                .filter(invoice -> invoice.kind() == InvoiceKind.REFUND)
                .findFirst().orElseThrow();
        String path = path(policy, due.id());

        mvc.perform(get(path).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("REFUND"))
                .andExpect(jsonPath("$.status").value("ISSUED"))
                .andExpect(jsonPath("$.refundOf").value("ANNULMENT"))
                .andExpect(jsonPath("$.instalment").doesNotExist())
                .andExpect(jsonPath("$.overdue").value(false))
                .andExpect(jsonPath("$.proposal").doesNotExist())
                .andExpect(jsonPath("$._templates").doesNotExist());
        String etag = mvc.perform(get(path).with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._templates.recordInvoiceRefund.method").value("POST"))
                .andExpect(jsonPath("$._templates.recordInvoiceRefund.target").value(path + "/refund"))
                .andExpect(jsonPath("$._templates.recordInvoiceRefund.properties[0].name").value("method"))
                .andExpect(jsonPath("$._templates.recordInvoiceRefund.properties[1].name").value("reference"))
                .andExpect(jsonPath("$._templates.requestPayment").doesNotExist())
                .andReturn().getResponse().getHeader("ETag");

        mvc.perform(refund(policy, due.id(), null).with(admin()))
                .andExpect(status().isPreconditionRequired());
        mvc.perform(refund(policy, due.id(), "\"99\"").with(admin()))
                .andExpect(status().isPreconditionFailed());
        mvc.perform(refund(policy, due.id(), etag).with(agent()))
                .andExpect(status().isForbidden());
        String refunded = mvc.perform(refund(policy, due.id(), etag).with(admin()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"" + (due.version() + 1) + "\""))
                .andExpect(jsonPath("$.status").value("REFUNDED"))
                .andExpect(jsonPath("$.refundMethod").value("BANK_TRANSFER"))
                .andExpect(jsonPath("$.refundReference").value("VIR-REMB-0042"))
                .andExpect(jsonPath("$.refundedBy").value("adm"))
                .andExpect(jsonPath("$.refundedAt").exists())
                .andExpect(jsonPath("$._templates").doesNotExist())
                .andReturn().getResponse().getHeader("ETag");
        mvc.perform(refund(policy, due.id(), refunded).with(admin()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
    }
}
