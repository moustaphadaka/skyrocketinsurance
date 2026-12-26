package com.skyrocket.core.common.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * Corps d'une réponse d'erreur RFC 9457, enrichi d'un code stable, des champs en cause et de pistes
 * de résolution (§9.5). Forme exacte du schéma {@code Problem} des contrats ; les textes sont dans la
 * langue de la requête.
 */
public record ProblemBody(
        String type,
        String title,
        int status,
        String detail,
        String instance,
        String code,
        boolean retryable,
        List<Violation> errors,
        List<Step> remediation,
        String traceId,
        @JsonInclude(JsonInclude.Include.NON_NULL) Long retryAfterSeconds) {

    /** Même problème avec le délai d'attente avant de refaire la demande (429). */
    public ProblemBody withRetryAfter(long seconds) {
        return new ProblemBody(type, title, status, detail, instance, code, retryable, errors, remediation, traceId,
                seconds);
    }

    /** Champ ou paramètre en cause. */
    public record Violation(String pointer, String code, String message) {}

    /** Piste de résolution ; méthode et cible omises quand elles sont absentes. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Step(String action, String description, String method, String href) {}
}
