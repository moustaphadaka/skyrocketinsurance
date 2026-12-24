package com.skyrocket.core.billing;

import static com.skyrocket.core.support.TestUsers.user;
import static org.hamcrest.Matchers.endsWith;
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
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Demandes de paiement par l'API (contrat {@code billing.yaml}) et téléphone du payeur simulé. */
class PaymentApiTest extends IntegrationTest {

    static final String PAYMENTS = "/api/v1/payment-requests";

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

    JwtRequestPostProcessor broker() {
        return user("courtier", fixtures.tenant, "BROKER");
    }

    static MockHttpServletRequestBuilder requestPayment(UUID quoteId, String phone) {
        String body = quoteId == null
                ? "{\"method\": \"ORANGE_MONEY\", \"payerPhone\": \"%s\"}".formatted(phone)
                : "{\"quoteId\": \"%s\", \"method\": \"ORANGE_MONEY\", \"payerPhone\": \"%s\"}".formatted(quoteId, phone);
        return post(PAYMENTS).contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .content(body);
    }

    static MockHttpServletRequestBuilder action(String href, String etag) {
        MockHttpServletRequestBuilder request = post(href).header("Idempotency-Key", UUID.randomUUID().toString());
        return etag == null ? request : request.header("If-Match", etag);
    }

    @Test
    void le_paiement_se_demande_se_suit_et_se_confirme() throws Exception {
        fixtures = BillingFixtures.withMerchant(quotes, box);
        Quote ready = fixtures.ready();

        mvc.perform(get(PAYMENTS).param("quoteId", ready.id().toString()).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(0)))
                .andExpect(jsonPath("$.proposal.currency").value("GNF"))
                .andExpect(jsonPath("$.proposal.instalment").value(1))
                .andExpect(jsonPath("$.proposal.payerPhone").value(fixtures.phone))
                .andExpect(jsonPath("$.proposal.methods[0]").value("ORANGE_MONEY"))
                .andExpect(jsonPath("$.proposal.merchant.holderKind").value("DISTRIBUTOR"))
                .andExpect(jsonPath("$.proposal.merchant.holderName").value("SkyRocket Insurance"))
                .andExpect(jsonPath("$._links.request.href").value(PAYMENTS));

        var created = mvc.perform(requestPayment(ready.id(), fixtures.phone).with(agent()))
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(header().string("Location", matchesPattern("^/api/v1/payment-requests/[0-9a-f-]{36}$")))
                .andExpect(jsonPath("$.reference").value(matchesPattern("^PAI-[0-9A-HJKMNP-TV-Z]{10}$")))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.quote.id").value(ready.id().toString()))
                .andExpect(jsonPath("$.quote.reference").value(ready.reference()))
                .andExpect(jsonPath("$.method").value("ORANGE_MONEY"))
                .andExpect(jsonPath("$.payerPhone").value(fixtures.phone))
                .andExpect(jsonPath("$.createdBy").value("agent"))
                .andExpect(jsonPath("$.confirmedAt").doesNotExist())
                .andExpect(jsonPath("$._links.quote.href").value("/api/v1/quotes/" + ready.id()))
                .andExpect(jsonPath("$._links.cancel.href").value(endsWith("/cancellation")))
                .andExpect(jsonPath("$._links.check.href").value(endsWith("/status-check")))
                .andReturn().getResponse();
        String location = created.getHeader("Location");
        String reference = JsonPath.read(created.getContentAsString(), "$.reference");

        mvc.perform(get("/dev/payments").param("phone", fixtures.phone))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].reference").value(reference))
                .andExpect(jsonPath("$[0].state").value("PENDING"));
        mvc.perform(post("/dev/payments/" + reference + "/confirmation"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("SUCCESS"));

        mvc.perform(get(location).with(agent()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"2\""))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.transactionId").exists())
                .andExpect(jsonPath("$.confirmedAt").exists())
                .andExpect(jsonPath("$._links.cancel").doesNotExist());
        mvc.perform(get(PAYMENTS).param("quoteId", ready.id().toString()).with(agent()))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].status").value("CONFIRMED"))
                .andExpect(jsonPath("$.proposal").doesNotExist())
                .andExpect(jsonPath("$._links.request").doesNotExist());
        mvc.perform(requestPayment(ready.id(), fixtures.phone).with(agent()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
    }

    @Test
    void un_telephone_invalide_rend_400_sous_payerPhone() throws Exception {
        fixtures = BillingFixtures.withMerchant(quotes, box);
        Quote ready = fixtures.ready();

        mvc.perform(requestPayment(ready.id(), "12").with(agent()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].pointer").value("/payerPhone"))
                .andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));
        mvc.perform(requestPayment(null, fixtures.phone).with(agent()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/quoteId"));
    }

    @Test
    void le_courtier_lit_mais_ne_demande_pas() throws Exception {
        fixtures = BillingFixtures.withMerchant(quotes, box);
        Quote ready = fixtures.ready();

        mvc.perform(get(PAYMENTS).param("quoteId", ready.id().toString()).with(broker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.proposal").doesNotExist());
        mvc.perform(requestPayment(ready.id(), fixtures.phone).with(broker())).andExpect(status().isForbidden());
        String location = mvc.perform(requestPayment(ready.id(), fixtures.phone).with(agent()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getHeader("Location");

        mvc.perform(get(PAYMENTS).param("quoteId", ready.id().toString()).with(broker()))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].status").value("PENDING"))
                .andExpect(jsonPath("$.items[0]._links.cancel").doesNotExist());
        mvc.perform(action(location + "/cancellation", "\"1\"").with(broker())).andExpect(status().isForbidden());
        mvc.perform(action(location + "/status-check", null).with(broker())).andExpect(status().isForbidden());

        mvc.perform(action(location + "/status-check", null).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.lastCheckedAt").exists());
        mvc.perform(action(location + "/cancellation", null).with(agent()))
                .andExpect(status().isPreconditionRequired());
        mvc.perform(action(location + "/cancellation", "\"1\"").with(agent()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"2\""))
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.cancelledBy").value("agent"));
    }
}
