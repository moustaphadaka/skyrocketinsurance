package com.skyrocket.core.common.web;

import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import com.skyrocket.kernel.error.Remediation;
import java.util.List;
import com.skyrocket.core.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@Import(ProblemDetailsAdviceTest.FailingController.class)
class ProblemDetailsAdviceTest extends IntegrationTest {

    @RestController
    static class FailingController {

        @GetMapping("/test/erreur-metier")
        String businessError() {
            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    LocalizedMessage.of(
                            "Le paramètre limit doit être compris entre 1 et 200.",
                            "The limit parameter must be between 1 and 200."),
                    List.of(new FieldViolation(
                            "/limit",
                            "OUT_OF_RANGE",
                            LocalizedMessage.of("Valeur attendue entre 1 et 200.", "Expected a value between 1 and 200."))),
                    List.of(new Remediation(
                            "reduceLimit",
                            LocalizedMessage.of("Demander 200 éléments au plus.", "Ask for 200 items at most."),
                            null,
                            null)));
        }

        @GetMapping("/test/erreur-inattendue")
        String unexpectedError() {
            throw new IllegalStateException("secret interne : mot de passe de la base");
        }
    }

    @Autowired
    MockMvc mvc;

    @Test
    void une_erreur_metier_devient_un_probleme_actionnable() throws Exception {
        mvc.perform(get("/test/erreur-metier").with(jwt()))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value("https://api.skyrocket.example/problems/validation-failed"))
                .andExpect(jsonPath("$.title").value("Requête invalide"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").value("Le paramètre limit doit être compris entre 1 et 200."))
                .andExpect(jsonPath("$.instance").value("/test/erreur-metier"))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.retryable").value(false))
                .andExpect(jsonPath("$.errors[0].pointer").value("/limit"))
                .andExpect(jsonPath("$.errors[0].code").value("OUT_OF_RANGE"))
                .andExpect(jsonPath("$.errors[0].message").value("Valeur attendue entre 1 et 200."))
                .andExpect(jsonPath("$.remediation[0].action").value("reduceLimit"))
                .andExpect(jsonPath("$.remediation[0].description").value("Demander 200 éléments au plus."))
                .andExpect(jsonPath("$.remediation[0].method").doesNotExist())
                .andExpect(jsonPath("$.traceId").value(matchesPattern("[0-9a-f]{32}")));
    }

    @Test
    void le_titre_le_detail_et_les_messages_suivent_la_langue_demandee() throws Exception {
        mvc.perform(get("/test/erreur-metier").with(jwt()).header("Accept-Language", "en-US,en;q=0.9"))
                .andExpect(jsonPath("$.title").value("Invalid request"))
                .andExpect(jsonPath("$.detail").value("The limit parameter must be between 1 and 200."))
                .andExpect(jsonPath("$.errors[0].message").value("Expected a value between 1 and 200."))
                .andExpect(jsonPath("$.remediation[0].description").value("Ask for 200 items at most."));
    }

    @Test
    void reprend_l_identifiant_de_trace_w3c_de_l_appelant() throws Exception {
        mvc.perform(get("/test/erreur-metier")
                        .with(jwt())
                        .header("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"))
                .andExpect(jsonPath("$.traceId").value("4bf92f3577b34da6a3ce929d0e0e4736"));
    }

    @Test
    void une_erreur_inattendue_ne_divulgue_rien() throws Exception {
        mvc.perform(get("/test/erreur-inattendue").with(jwt()))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.retryable").value(true))
                .andExpect(content().string(not(containsString("secret"))));
    }

    @Test
    void une_methode_non_prise_en_charge_devient_un_probleme_405() throws Exception {
        mvc.perform(post("/test/erreur-metier").with(jwt()))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
    }

    @Test
    void une_route_inconnue_devient_un_probleme_404() throws Exception {
        mvc.perform(get("/api/v1/inexistant").with(jwt()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void sans_jeton_l_api_repond_401_avec_une_piste() throws Exception {
        mvc.perform(get("/api/v1/catalog/products"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists("WWW-Authenticate"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"))
                .andExpect(jsonPath("$.remediation[0].action").value("obtainToken"))
                .andExpect(jsonPath("$.remediation[0].href").value("/.well-known/oauth-protected-resource"));
    }

    @Test
    void un_jeton_invalide_repond_401() throws Exception {
        mvc.perform(get("/api/v1/catalog/products").header("Authorization", "Bearer pas-un-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }
}
