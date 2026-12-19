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
    void retrouve_le_code_d_un_statut_http() {
        assertThat(ErrorCode.forStatus(400)).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(ErrorCode.forStatus(401)).isEqualTo(ErrorCode.AUTHENTICATION_REQUIRED);
        assertThat(ErrorCode.forStatus(403)).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(ErrorCode.forStatus(404)).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        assertThat(ErrorCode.forStatus(405)).isEqualTo(ErrorCode.METHOD_NOT_ALLOWED);
        assertThat(ErrorCode.forStatus(406)).isEqualTo(ErrorCode.NOT_ACCEPTABLE);
        assertThat(ErrorCode.forStatus(415)).isEqualTo(ErrorCode.UNSUPPORTED_MEDIA_TYPE);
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
        var violation = new FieldViolation("/limit", "OUT_OF_RANGE", "Valeur attendue entre 1 et 200.");
        var piste = new Remediation("reduceLimit", "Demander 200 éléments au plus", null, null);

        var exception = new BusinessException(
                ErrorCode.VALIDATION_FAILED, "limit hors bornes", List.of(violation), List.of(piste));

        assertThat(exception.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(exception.getMessage()).isEqualTo("limit hors bornes");
        assertThat(exception.violations()).containsExactly(violation);
        assertThat(exception.remediation()).containsExactly(piste);
        assertThat(new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "absent").violations()).isEmpty();
    }
}
