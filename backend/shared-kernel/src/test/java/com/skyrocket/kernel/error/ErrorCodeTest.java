package com.skyrocket.kernel.error;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class ErrorCodeTest {

    @Test
    void chaque_code_a_un_statut_http_et_un_identifiant_d_url() {
        assertThat(ErrorCode.TENANT_CONTEXT_MISSING.status()).isEqualTo(403);
        assertThat(ErrorCode.TENANT_CONTEXT_MISSING.slug()).isEqualTo("tenant-context-missing");
        assertThat(ErrorCode.TENANT_CONTEXT_MISSING.retryable()).isFalse();
        assertThat(ErrorCode.VALIDATION_FAILED.status()).isEqualTo(400);
        assertThat(ErrorCode.AUTHENTICATION_REQUIRED.status()).isEqualTo(401);
        assertThat(ErrorCode.ACCESS_DENIED.status()).isEqualTo(403);
        assertThat(ErrorCode.RESOURCE_NOT_FOUND.status()).isEqualTo(404);
        assertThat(ErrorCode.INTERNAL_ERROR.status()).isEqualTo(500);
        assertThat(ErrorCode.INTERNAL_ERROR.retryable()).isTrue();
    }

    @Test
    void codes_de_concurrence_d_idempotence_et_du_cycle_de_vie() {
        assertThat(ErrorCode.PRECONDITION_FAILED.status()).isEqualTo(412);
        assertThat(ErrorCode.PRECONDITION_REQUIRED.status()).isEqualTo(428);
        assertThat(ErrorCode.IDEMPOTENCY_KEY_REUSED.status()).isEqualTo(422);
        assertThat(ErrorCode.IDEMPOTENCY_KEY_REUSED.slug()).isEqualTo("idempotency-key-reused");
        assertThat(ErrorCode.IDEMPOTENCY_KEY_IN_USE.status()).isEqualTo(409);
        assertThat(ErrorCode.IDEMPOTENCY_KEY_IN_USE.retryable()).isTrue();
        assertThat(ErrorCode.RESOURCE_ALREADY_EXISTS.status()).isEqualTo(409);
        assertThat(ErrorCode.INVALID_STATE_TRANSITION.status()).isEqualTo(409);
        assertThat(ErrorCode.OPEN_VERSION_EXISTS.status()).isEqualTo(409);
        assertThat(ErrorCode.PRODUCT_CHECKS_FAILED.status()).isEqualTo(422);
        assertThat(ErrorCode.SEPARATION_OF_DUTIES.status()).isEqualTo(403);
        assertThat(ErrorCode.DELEGATION_EXCEEDED.status()).isEqualTo(403);
        assertThat(ErrorCode.DELEGATION_EXCEEDED.slug()).isEqualTo("delegation-exceeded");
        assertThat(ErrorCode.DELEGATION_EXCEEDED.retryable()).isFalse();
        assertThat(ErrorCode.APPROVAL_FINGERPRINT_MISMATCH.status()).isEqualTo(409);
        assertThat(ErrorCode.PRICING_FAILED.status()).isEqualTo(422);
        assertThat(ErrorCode.PRICING_FAILED.slug()).isEqualTo("pricing-failed");
        assertThat(ErrorCode.PRECONDITION_FAILED.retryable()).isFalse();
        assertThat(ErrorCode.RESOURCE_IN_USE.status()).isEqualTo(409);
        assertThat(ErrorCode.RESOURCE_IN_USE.slug()).isEqualTo("resource-in-use");
        assertThat(ErrorCode.IDENTITY_PROVIDER_UNAVAILABLE.status()).isEqualTo(503);
        assertThat(ErrorCode.IDENTITY_PROVIDER_UNAVAILABLE.retryable()).isTrue();
        assertThat(ErrorCode.IDENTITY_PROVIDER_UNAVAILABLE.slug()).isEqualTo("identity-provider-unavailable");
        assertThat(ErrorCode.PARTY_DUPLICATE_SUSPECTED.status()).isEqualTo(409);
        assertThat(ErrorCode.PARTY_DUPLICATE_SUSPECTED.retryable()).isFalse();
        assertThat(ErrorCode.PARTY_DUPLICATE_SUSPECTED.slug()).isEqualTo("party-duplicate-suspected");
        assertThat(ErrorCode.PRODUCT_NOT_SELLABLE.status()).isEqualTo(409);
        assertThat(ErrorCode.PRODUCT_NOT_SELLABLE.retryable()).isFalse();
        assertThat(ErrorCode.PRODUCT_NOT_SELLABLE.slug()).isEqualTo("product-not-sellable");
        assertThat(ErrorCode.QUOTE_PRICE_CHANGED.status()).isEqualTo(409);
        assertThat(ErrorCode.QUOTE_PRICE_CHANGED.retryable()).isFalse();
        assertThat(ErrorCode.QUOTE_PRICE_CHANGED.slug()).isEqualTo("quote-price-changed");
        assertThat(ErrorCode.UNDERWRITING_RULE.status()).isEqualTo(409);
        assertThat(ErrorCode.UNDERWRITING_RULE.retryable()).isFalse();
        assertThat(ErrorCode.UNDERWRITING_RULE.slug()).isEqualTo("underwriting-rule");
    }

    @Test
    void codes_de_la_validation_au_nom_d_un_autre() {
        assertThat(ErrorCode.ADMIN_CODE_NOT_SET.status()).isEqualTo(409);
        assertThat(ErrorCode.ADMIN_CODE_NOT_SET.retryable()).isFalse();
        assertThat(ErrorCode.ADMIN_CODE_NOT_SET.slug()).isEqualTo("admin-code-not-set");
        assertThat(ErrorCode.ADMIN_CODE_LOCKED.status()).isEqualTo(429);
        assertThat(ErrorCode.ADMIN_CODE_LOCKED.retryable()).isTrue();
        assertThat(ErrorCode.ADMIN_CODE_LOCKED.slug()).isEqualTo("admin-code-locked");
        assertThat(ErrorCode.ON_BEHALF_NOT_NEEDED.status()).isEqualTo(409);
        assertThat(ErrorCode.ON_BEHALF_NOT_NEEDED.retryable()).isFalse();
        assertThat(ErrorCode.ON_BEHALF_NOT_NEEDED.slug()).isEqualTo("on-behalf-not-needed");
        assertThat(ErrorCode.ADMIN_VALIDATION_UNAVAILABLE.status()).isEqualTo(503);
        assertThat(ErrorCode.ADMIN_VALIDATION_UNAVAILABLE.retryable()).isTrue();
        assertThat(ErrorCode.ADMIN_VALIDATION_UNAVAILABLE.slug()).isEqualTo("admin-validation-unavailable");
    }

    @Test
    void un_message_se_lit_en_francais_ou_en_anglais() {
        var message = LocalizedMessage.of("Limite invalide", "Invalid limit");

        assertThat(message.in("en")).isEqualTo("Invalid limit");
        assertThat(message.in("fr")).isEqualTo("Limite invalide");
        assertThat(message.in("pu")).isEqualTo("Limite invalide");
        assertThat(LocalizedMessage.same("AUTO-PART-GN").in("en")).isEqualTo("AUTO-PART-GN");
    }

    @Test
    void retrouve_le_code_d_un_statut_http() {
        assertThat(ErrorCode.forStatus(400)).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(ErrorCode.forStatus(401)).isEqualTo(ErrorCode.AUTHENTICATION_REQUIRED);
        assertThat(ErrorCode.forStatus(403)).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(ErrorCode.forStatus(404)).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        assertThat(ErrorCode.forStatus(405)).isEqualTo(ErrorCode.METHOD_NOT_ALLOWED);
        assertThat(ErrorCode.forStatus(406)).isEqualTo(ErrorCode.NOT_ACCEPTABLE);
        assertThat(ErrorCode.forStatus(415)).isEqualTo(ErrorCode.UNSUPPORTED_MEDIA_TYPE);
        assertThat(ErrorCode.forStatus(412)).isEqualTo(ErrorCode.PRECONDITION_FAILED);
        assertThat(ErrorCode.forStatus(428)).isEqualTo(ErrorCode.PRECONDITION_REQUIRED);
        assertThat(ErrorCode.forStatus(422)).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(ErrorCode.forStatus(503)).isEqualTo(ErrorCode.INTERNAL_ERROR);
    }

    @Test
    void chaque_code_a_un_titre_en_francais_et_en_anglais() {
        for (ErrorCode code : ErrorCode.values()) {
            assertThat(code.title("fr")).as(code.name()).isNotBlank();
            assertThat(code.title("en")).as(code.name()).isNotBlank().isNotEqualTo(code.title("fr"));
        }
        assertThat(ErrorCode.RESOURCE_NOT_FOUND.title("en")).isEqualTo("Resource not found");
        assertThat(ErrorCode.RESOURCE_NOT_FOUND.title("pu")).isEqualTo("Ressource introuvable");
    }

    @Test
    void une_exception_metier_porte_son_code_ses_champs_et_ses_pistes() {
        var violation = new FieldViolation(
                "/limit", "OUT_OF_RANGE", LocalizedMessage.of("Valeur attendue entre 1 et 200.", "Expected 1 to 200."));
        var piste = new Remediation(
                "reduceLimit", LocalizedMessage.of("Demander 200 éléments au plus", "Ask for 200 items at most"), null, null);

        var exception = new BusinessException(
                ErrorCode.VALIDATION_FAILED,
                LocalizedMessage.of("limit hors bornes", "limit out of range"),
                List.of(violation),
                List.of(piste));

        assertThat(exception.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(exception.getMessage()).isEqualTo("limit hors bornes");
        assertThat(exception.detail().in("en")).isEqualTo("limit out of range");
        assertThat(exception.violations()).containsExactly(violation);
        assertThat(exception.remediation()).containsExactly(piste);
        assertThat(new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, LocalizedMessage.of("absent", "missing"))
                        .violations())
                .isEmpty();
    }
}
