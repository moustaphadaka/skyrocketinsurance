package com.skyrocket.core.docai.checks;

import java.time.LocalDate;

/**
 * Données du dossier auxquelles les pièces se comparent : nom du client, date de référence (date d'effet du devis),
 * immatriculation et puissance fiscale déclarées (nulles si non déclarées : la comparaison n'a pas lieu).
 */
public record DossierContext(String partyName, LocalDate referenceDate, String declaredPlate,
        Integer declaredFiscalPower) {
}
