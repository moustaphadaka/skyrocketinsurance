package com.skyrocket.core.party;

import com.skyrocket.core.messaging.MessageChannel;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Client : personne physique ({@code person}) ou morale ({@code organization}), une adresse au plus, ses
 * identifiants, ses contacts et l'historique de ses consentements, du plus ancien au plus récent ; sa langue et son
 * canal préférés pour les messages de l'assureur (WhatsApp à défaut).
 */
public record Party(
        UUID id,
        PartyKind kind,
        Person person,
        Organization organization,
        Address address,
        List<PartyIdentifier> identifiers,
        List<PartyContact> contacts,
        List<Consent> consents,
        String preferredLanguage,
        MessageChannel preferredChannel,
        Instant createdAt,
        String createdBy,
        Instant updatedAt,
        String updatedBy,
        long version) {

    public Party {
        identifiers = List.copyOf(identifiers);
        contacts = List.copyOf(contacts);
        consents = List.copyOf(consents);
        preferredChannel = preferredChannel == null ? MessageChannel.WHATSAPP : preferredChannel;
    }

    /** Personne physique. {@code gender} vaut {@code F}, {@code M} ou {@code null}. */
    public record Person(String firstName, String lastName, LocalDate birthDate, String gender) {}

    /** Personne morale : raison sociale et forme juridique facultative. */
    public record Organization(String legalName, String legalForm) {}

    /** Adresse souple : division administrative, texte libre, coordonnées GPS et Plus Code facultatifs. */
    public record Address(String divisionCode, String line, BigDecimal latitude, BigDecimal longitude, String plusCode) {}

    /** « Prénom NOM » pour une personne, la raison sociale pour une organisation. */
    public String displayName() {
        return kind == PartyKind.PERSON
                ? person.firstName() + " " + person.lastName().toUpperCase(Locale.ROOT)
                : organization.legalName();
    }

    /** Téléphone principal, à défaut le premier ; {@code null} sans téléphone. */
    public String primaryPhone() {
        return contacts.stream()
                .filter(contact -> contact.kind() == ContactKind.PHONE)
                .sorted((a, b) -> Boolean.compare(b.primary(), a.primary()))
                .map(PartyContact::value)
                .findFirst()
                .orElse(null);
    }

    /** Dernier consentement de chaque finalité recueillie. */
    public Map<ConsentPurpose, Consent> currentConsents() {
        Map<ConsentPurpose, Consent> current = new LinkedHashMap<>();
        consents.forEach(consent -> current.put(consent.purpose(), consent));
        return current;
    }

    /** Niveau de KYC à la date donnée (voir {@link KycLevel}). */
    public KycLevel kycLevel(LocalDate day) {
        if (primaryPhone() == null) {
            return KycLevel.NONE;
        }
        Set<String> identity = kind == PartyKind.PERSON
                ? PartyIdentifier.PERSON_IDENTITY
                : PartyIdentifier.ORGANIZATION_IDENTITY;
        boolean identified = identifiers.stream()
                .anyMatch(identifier -> identity.contains(identifier.type()) && identifier.validOn(day));
        return identified ? KycLevel.IDENTIFIED : KycLevel.BASIC;
    }
}
