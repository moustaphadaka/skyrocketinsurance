package com.skyrocket.core.product.studio;

import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.ArrayList;
import java.util.List;

/**
 * Demande d'une nouvelle version d'un produit : copie de la définition de {@code basedOn}, numérotée
 * après le plus grand numéro existant.
 *
 * @param kind {@code MAJOR} (2.0 après 1.3) ou {@code MINOR} (1.4 après 1.3)
 */
public record CreateVersionRequest(String basedOn, String kind) {

    enum Kind {
        MAJOR,
        MINOR
    }

    List<FieldViolation> violations() {
        List<FieldViolation> violations = new ArrayList<>();
        if (basedOn == null || basedOn.isEmpty()) {
            violations.add(required("/basedOn"));
        }
        if (kind == null || kind.isEmpty()) {
            violations.add(required("/kind"));
        } else if (!kind.equals("MAJOR") && !kind.equals("MINOR")) {
            violations.add(new FieldViolation("/kind", "UNKNOWN_VALUE", LocalizedMessage.of(
                    "Type de version inconnu : " + kind + " (attendu : MAJOR, MINOR).",
                    "Unknown version kind: " + kind + " (expected: MAJOR, MINOR).")));
        }
        return violations;
    }

    Kind versionKind() {
        return Kind.valueOf(kind);
    }

    private static FieldViolation required(String pointer) {
        return new FieldViolation(pointer, "REQUIRED", LocalizedMessage.of("Valeur obligatoire.", "Value required."));
    }
}
