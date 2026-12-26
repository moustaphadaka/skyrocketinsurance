package com.skyrocket.core.docai;

import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.List;

/**
 * Pièces du dossier de souscription (§7.2) lues par l'IA documentaire, avec leur libellé et leurs champs obligatoires
 * (les autres champs lus sont facultatifs : nature et nationalité de la pièce d'identité, date d'expiration et de
 * naissance du permis, marque, modèle, énergie et première mise en circulation du véhicule).
 */
public enum DocumentType {
    IDENTITY(LocalizedMessage.of("Pièce d'identité", "Identity document"),
            List.of("surname", "givenNames", "birthDate", "documentNumber", "expiryDate"),
            List.of("documentKind", "nationality")),
    DRIVING_LICENCE(LocalizedMessage.of("Permis de conduire", "Driving licence"),
            List.of("surname", "givenNames", "licenceNumber", "categories"),
            List.of("expiryDate", "birthDate")),
    VEHICLE_REGISTRATION(LocalizedMessage.of("Carte grise", "Vehicle registration certificate"),
            List.of("plate", "vin", "fiscalPower", "ownerName"),
            List.of("make", "model", "energy", "firstRegistrationDate")),
    VEHICLE_PHOTO(LocalizedMessage.of("Photo du véhicule", "Vehicle photo"), List.of("plate"), List.of());

    private final LocalizedMessage label;
    private final List<String> requiredFields;
    private final List<String> optionalFields;

    DocumentType(LocalizedMessage label, List<String> requiredFields, List<String> optionalFields) {
        this.label = label;
        this.requiredFields = requiredFields;
        this.optionalFields = optionalFields;
    }

    public LocalizedMessage label() {
        return label;
    }

    public List<String> requiredFields() {
        return requiredFields;
    }

    public List<String> optionalFields() {
        return optionalFields;
    }
}
