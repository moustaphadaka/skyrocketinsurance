package com.skyrocket.core.product.studio;

import com.skyrocket.core.org.OnBehalfRequest;
import com.skyrocket.core.product.studio.lifecycle.StudioAction;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/**
 * Corps d'une transition de l'atelier : commentaire (demande de corrections, visa), motif (rejet,
 * suspension, retrait) ou date de début de commercialisation (publication). Les champs sans objet pour
 * l'action sont ignorés. {@code onBehalf} : recours de l'administrateur au nom du valideur attendu (ADR-0049).
 */
public record ActionInput(String comment, String reason, String commercialStart, OnBehalfRequest onBehalf) {

    static final int MAX_TEXT = 2000;
    static final ActionInput EMPTY = new ActionInput(null, null, null, null);

    /** Erreurs de forme pour {@code action}, la date du jour (UTC) étant {@code today}. */
    List<FieldViolation> violations(StudioAction action, LocalDate today) {
        List<FieldViolation> violations = new ArrayList<>();
        switch (action) {
            case REQUEST_LEGAL_CHANGES, REQUEST_CARRIER_CHANGES -> text(violations, "/comment", comment, true);
            case APPROVE_LEGAL, APPROVE_CARRIER -> text(violations, "/comment", comment, false);
            case REJECT, SUSPEND, RETIRE -> text(violations, "/reason", reason, true);
            case PUBLISH -> {
                if (commercialStart == null || commercialStart.isBlank()) {
                    violations.add(required("/commercialStart"));
                } else {
                    try {
                        LocalDate start = LocalDate.parse(commercialStart);
                        if (start.isBefore(today)) {
                            violations.add(new FieldViolation("/commercialStart", "OUT_OF_RANGE", LocalizedMessage.of(
                                    "La date de début de commercialisation ne peut pas être passée (au plus tôt : " + today + ").",
                                    "The commercial start date cannot be in the past (earliest: " + today + ").")));
                        }
                    } catch (DateTimeParseException e) {
                        violations.add(new FieldViolation("/commercialStart", "INVALID_FORMAT", LocalizedMessage.of(
                                "Date attendue au format AAAA-MM-JJ.", "Date expected as YYYY-MM-DD.")));
                    }
                }
            }
            default -> {}
        }
        return violations;
    }

    /** Date de début de commercialisation d'une demande de publication recevable. */
    LocalDate commercialStartDate() {
        return LocalDate.parse(commercialStart);
    }

    private static void text(List<FieldViolation> violations, String pointer, String value, boolean required) {
        if (value == null || value.isBlank()) {
            if (required) {
                violations.add(required(pointer));
            }
        } else if (value.length() > MAX_TEXT) {
            violations.add(new FieldViolation(pointer, "TOO_LONG", LocalizedMessage.of(
                    "Au plus " + MAX_TEXT + " caractères.", "At most " + MAX_TEXT + " characters.")));
        }
    }

    private static FieldViolation required(String pointer) {
        return new FieldViolation(pointer, "REQUIRED", LocalizedMessage.of("Valeur obligatoire.", "Value required."));
    }
}
