package com.skyrocket.core.common.web;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import com.skyrocket.kernel.error.Remediation;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;

/**
 * Contrôle de concurrence optimiste (§9.6) : l'ETag d'une ressource est son numéro de version entre
 * guillemets, et toute modification renvoie, dans {@code If-Match}, l'ETag de la version lue.
 *
 * <p>Seule une version précise est acceptée : {@code If-Match: *} ne correspond à aucune version et
 * n'évite donc pas le contrôle.
 */
public final class EntityTags {

    public static final String IF_MATCH = "If-Match";

    private EntityTags() {}

    /** ETag fort d'une version : {@code "3"}. */
    public static String of(long version) {
        return "\"" + version + "\"";
    }

    /**
     * Vérifie que la requête vise la version {@code current} de la ressource.
     *
     * @throws BusinessException {@code PRECONDITION_REQUIRED} (428) sans {@code If-Match} ;
     *     {@code PRECONDITION_FAILED} (412) si aucun ETag donné ne correspond, avec la piste de relecture
     *     de {@code selfHref}
     */
    public static void requireMatch(HttpServletRequest request, long current, String selfHref) {
        String header = request.getHeader(IF_MATCH);
        if (header == null || header.isBlank()) {
            throw new BusinessException(
                    ErrorCode.PRECONDITION_REQUIRED,
                    LocalizedMessage.of(
                            "L'en-tête If-Match est requis : renvoyez l'ETag de la version que vous modifiez.",
                            "The If-Match header is required: send back the ETag of the version you are changing."),
                    List.of(new FieldViolation(
                            "/headers/" + IF_MATCH,
                            "REQUIRED",
                            LocalizedMessage.of("En-tête obligatoire.", "Required header."))),
                    List.of(reload(selfHref)));
        }
        String expected = of(current);
        for (String tag : header.split(",")) {
            String candidate = tag.strip();
            if (candidate.startsWith("W/")) {
                candidate = candidate.substring(2);
            }
            if (candidate.equals(expected)) {
                return;
            }
        }
        throw new BusinessException(
                ErrorCode.PRECONDITION_FAILED,
                LocalizedMessage.of(
                        "La ressource a été modifiée depuis votre lecture (version actuelle : " + current + ").",
                        "The resource changed since you read it (current version: " + current + ")."),
                List.of(),
                List.of(reload(selfHref)));
    }

    private static Remediation reload(String selfHref) {
        return new Remediation(
                "reloadResource",
                LocalizedMessage.of(
                        "Relire la ressource pour obtenir sa version actuelle (en-tête ETag), puis refaire la modification.",
                        "Reload the resource to get its current version (ETag header), then redo the change."),
                "GET",
                selfHref);
    }
}
