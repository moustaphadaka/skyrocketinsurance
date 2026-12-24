package com.skyrocket.core.billing;

import static com.skyrocket.core.support.TestUsers.user;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Caisse agence par l'API (contrat {@code billing.yaml}) : ouverture, encaissement, clôture, approbation. */
class CashApiTest extends IntegrationTest {

    static final String SESSIONS = "/api/v1/cash-sessions";

    @Autowired
    MockMvc mvc;

    @Autowired
    QuoteService quotes;

    @Autowired
    MemoryMessageBox box;

    BillingFixtures fixtures;

    JwtRequestPostProcessor agent() {
        return user("agent", fixtures.tenant, "UNDERWRITER");
    }

    JwtRequestPostProcessor adm() {
        return user("adm", fixtures.tenant, "TENANT_ADMIN");
    }

    static MockHttpServletRequestBuilder json(String href, String etag, String body) {
        MockHttpServletRequestBuilder request = post(href).contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .content(body);
        return etag == null ? request : request.header("If-Match", etag);
    }

    @Test
    void la_caisse_s_ouvre_encaisse_se_cloture_et_s_approuve() throws Exception {
        fixtures = BillingFixtures.withBank(quotes, box);
        Quote ready = fixtures.ready();

        var opened = mvc.perform(json(SESSIONS, null, "{\"openingFloat\": 50000}").with(agent()))
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(header().string("Location", matchesPattern("^/api/v1/cash-sessions/[0-9a-f-]{36}$")))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.cashier").value("agent"))
                .andExpect(jsonPath("$.currency").value("GNF"))
                .andExpect(jsonPath("$.openingFloat").value(50000))
                .andExpect(jsonPath("$.receiptCount").value(0))
                .andExpect(jsonPath("$._links.close.href").value(matchesPattern("^.*/closure$")))
                .andReturn().getResponse();
        String location = opened.getHeader("Location");
        String id = JsonPath.read(opened.getContentAsString(), "$.id");

        var cash = mvc.perform(json("/api/v1/payment-requests", null,
                        "{\"quoteId\": \"%s\", \"method\": \"CASH\", \"payerName\": \"Mamadou Diallo\"}"
                                .formatted(ready.id())).with(agent()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.receiptNumber").value(matchesPattern("^REC-\\d{4}-000001$")))
                .andExpect(jsonPath("$.cashSessionId").value(id))
                .andExpect(jsonPath("$.confirmedBy").value("agent"))
                .andReturn().getResponse().getContentAsString();
        BigDecimal amount = new BigDecimal(JsonPath.read(cash, "$.amount").toString());

        mvc.perform(get(SESSIONS).param("mine", "true").param("status", "OPEN").with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0].receipts").doesNotExist());
        mvc.perform(get(location).with(agent()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.receiptCount").value(1))
                .andExpect(jsonPath("$.cashTotal").value(amount.doubleValue()))
                .andExpect(jsonPath("$.expectedAmount").value(amount.add(new BigDecimal("50000")).doubleValue()))
                .andExpect(jsonPath("$.receipts", hasSize(1)))
                .andExpect(jsonPath("$.receipts[0].quote.id").value(ready.id().toString()))
                .andExpect(jsonPath("$.receipts[0].payerName").value("Mamadou Diallo"));

        mvc.perform(json(location + "/closure", null, "{\"countedAmount\": 1}").with(agent()))
                .andExpect(status().isPreconditionRequired());
        mvc.perform(json(location + "/closure", "\"0\"", """
                        {"countedAmount": %s, "depositReference": "BRD-0001"}
                        """.formatted(amount.add(new BigDecimal("50000")).toPlainString())).with(agent()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.status").value("CLOSED"))
                .andExpect(jsonPath("$.discrepancy").value(0))
                .andExpect(jsonPath("$.depositReference").value("BRD-0001"))
                .andExpect(jsonPath("$._links.close").doesNotExist());

        mvc.perform(get(SESSIONS).param("status", "CLOSED").with(adm()))
                .andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0]._links.approve.href").value(location + "/approval"));
        mvc.perform(json(location + "/approval", "\"1\"", "{}").with(agent())).andExpect(status().isForbidden());
        mvc.perform(json(location + "/approval", "\"1\"", "{\"comment\": \"Conforme au bordereau.\"}").with(adm()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.approvedBy").value("adm"))
                .andExpect(jsonPath("$.approvalComment").value("Conforme au bordereau."));
    }

    @Test
    void un_ecart_sans_justification_rend_400_sous_justification() throws Exception {
        fixtures = BillingFixtures.withBank(quotes, box);

        String location = mvc.perform(json(SESSIONS, null, "{\"openingFloat\": 10000}").with(agent()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getHeader("Location");
        mvc.perform(json(SESSIONS, null, "{\"openingFloat\": 10000}").with(agent()))
                .andExpect(status().isConflict());
        mvc.perform(json(SESSIONS, null, "{}").with(adm()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/openingFloat"));

        mvc.perform(json(location + "/closure", "\"0\"", "{\"countedAmount\": 9000}").with(agent()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].pointer").value("/justification"));
        mvc.perform(json(location + "/closure", "\"0\"", "{\"countedAmount\": \"neuf mille\"}").with(agent()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/countedAmount"));
    }
}
