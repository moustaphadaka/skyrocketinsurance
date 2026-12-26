package com.skyrocket.core.docai.checks;

import java.time.LocalDate;

/**
 * Bande de lecture automatique lue : validité de tous les chiffres de contrôle, numéro du document, dates de naissance
 * et d'expiration (nulles si illisibles), nom et prénoms.
 */
public record MrzResult(boolean valid, String documentNumber, LocalDate birthDate, LocalDate expiryDate, String surname,
        String givenNames) {
}
