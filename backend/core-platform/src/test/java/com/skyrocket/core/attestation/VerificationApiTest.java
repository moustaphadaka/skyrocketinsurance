package com.skyrocket.core.attestation;

import static com.skyrocket.core.billing.BillingFixtures.ADMIN;
import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.policy.Policy;
import com.skyrocket.core.policy.PolicyService;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** Vérification publique d'une attestation (§5.9) : sans jeton, page et JSON minimaux, 404 sans la bonne signature. */
class VerificationApiTest extends IntegrationTest {

    static final String CSP = "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'";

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
    Attestations attestations;

    @Autowired
    MemoryMessageBox box;

    BillingFixtures fixtures;

    /** Attestation d'un contrat émis depuis un devis déclarant l'immatriculation {@code plate}. */
    Attestation issued(String plate) {
        fixtures = BillingFixtures.withQuestionnaire(quotes, box, plate);
        Quote ready = fixtures.ready();
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        Policy policy = fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY));
        return fixtures.as(() -> policies.attestation(AGENT, policy.id())).orElseThrow();
    }

    /** Chemin et requête de l'adresse de vérification, sans l'hôte. */
    String path(Attestation attestation) {
        String url = attestation != null ? attestations.verificationUrl(attestation) : null;
        return url.substring(url.indexOf("/verify/"));
    }

    @Test
    void la_verification_publique_repond_sans_jeton_en_json_et_en_html() throws Exception {
        Attestation attestation = issued("RC-4521-AB");

        String json = mvc.perform(get(path(attestation)).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(header().string("X-Robots-Tag", "noindex, nofollow"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(jsonPath("$.number").value(attestation.number()))
                .andExpect(jsonPath("$.status").value("NOT_YET_VALID"))
                .andExpect(jsonPath("$.plate").value("RC-4521-AB"))
                .andExpect(jsonPath("$.insurer").value(attestation.insurer()))
                .andExpect(jsonPath("$.startsAt").value(attestation.startsAt().toString()))
                .andExpect(jsonPath("$.endsOn").value(attestation.endsOn().toString()))
                .andExpect(jsonPath("$.checkedAt").exists())
                .andExpect(jsonPath("$.revokedAt").doesNotExist())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(json).doesNotContain("DIALLO", "POL-", "holder");

        String french = mvc.perform(get(path(attestation)).accept(MediaType.TEXT_HTML).header("Accept-Language", "fr"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(header().string("Content-Security-Policy", CSP))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(french).contains("<html lang=\"fr\">", "Attestation pas encore en vigueur", attestation.number(),
                "RC-4521-AB", attestation.insurer(), "Période de garantie").doesNotContain("DIALLO", "<script");

        String english = mvc.perform(get(path(attestation)).accept(MediaType.TEXT_HTML).header("Accept-Language", "en"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(english).contains("<html lang=\"en\">", "Certificate not yet in force", "Period of cover");

        fixtures.as(() -> attestations.revoke(ADMIN, attestation.id(), version -> { }, "Erreur de véhicule"));
        String revoked = mvc.perform(get(path(attestation)).accept(MediaType.TEXT_HTML))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(revoked).contains("Attestation annulée", "Annulée le").doesNotContain("Erreur de véhicule");
        mvc.perform(get(path(attestation)).accept(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value("REVOKED"))
                .andExpect(jsonPath("$.revokedAt").exists())
                .andExpect(jsonPath("$.revocationReason").doesNotExist());
    }

    @Test
    void une_signature_fausse_donne_404() throws Exception {
        Attestation attestation = issued("RC-4521-AB");
        String good = path(attestation);
        String id = attestation.id().toString();

        mvc.perform(get(good.substring(0, good.length() - 1) + (good.endsWith("A") ? "B" : "A"))
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        mvc.perform(get("/verify/attestations/" + id).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound());
        mvc.perform(get("/verify/attestations/pas-un-identifiant?s=abc").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound());
        mvc.perform(get("/verify/attestations/" + UUID.randomUUID() + good.substring(good.indexOf("?")))
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound());
        String html = mvc.perform(get("/verify/attestations/" + id + "?s=AAAAAAAAAAAAAAAAAAAAAA")
                        .accept(MediaType.TEXT_HTML).header("Accept-Language", "fr"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(header().string("Content-Security-Policy", CSP))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("Attestation introuvable").doesNotContain(attestation.number());
    }

    @Test
    void la_page_echappe_le_html_de_la_plaque() throws Exception {
        Attestation attestation = issued("<b>RC\"1'</b>");

        String html = mvc.perform(get(path(attestation)).accept(MediaType.TEXT_HTML))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(html).contains("&lt;b&gt;RC&quot;1&#39;&lt;/b&gt;").doesNotContain("<b>RC");
    }
}
