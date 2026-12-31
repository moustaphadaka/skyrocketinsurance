package com.skyrocket.core.org;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Demande de validation « au nom de » portée par le corps d'une action ({@code onBehalf}) : motif et code personnel
 * de l'administrateur. Le code n'apparaît jamais dans {@link #toString()}.
 *
 * @param reason motif, de 10 à 500 caractères
 * @param code code personnel de validation de l'administrateur
 */
public record OnBehalfRequest(String reason, String code) {

    /** Demande du corps JSON ({@code onBehalf}) ; {@code null} sans corps ou sans demande, 400 si ce n'est pas un objet. */
    public static OnBehalfRequest from(JsonNode body) {
        JsonNode node = body == null ? null : body.get("onBehalf");
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isObject()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                    LocalizedMessage.of("La demande au nom d'un autre est mal formée.",
                            "The on-behalf request is malformed."),
                    List.of(new FieldViolation("/onBehalf", "INVALID_TYPE", LocalizedMessage.of(
                            "Objet attendu : motif et code.", "Object expected: reason and code."))),
                    List.of());
        }
        return new OnBehalfRequest(text(node, "reason"), text(node, "code"));
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || !value.isString() ? null : value.asString();
    }

    @Override
    public String toString() {
        return "OnBehalfRequest[reason=" + reason + ", code=***]";
    }
}
