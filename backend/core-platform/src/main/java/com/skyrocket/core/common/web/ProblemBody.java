package com.skyrocket.core.common.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.kernel.error.FieldViolation;
import java.util.List;

/**
 * Corps d'une réponse d'erreur RFC 9457, enrichi d'un code stable, des champs en cause et de pistes
 * de résolution (§9.5). Forme exacte du schéma {@code Problem} des contrats.
 */
public record ProblemBody(
        String type,
        String title,
        int status,
        String detail,
        String instance,
        String code,
        boolean retryable,
        List<FieldViolation> errors,
        List<Step> remediation,
        String traceId) {

    /** Piste de résolution ; méthode et cible omises quand elles sont absentes. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Step(String action, String description, String method, String href) {}
}
