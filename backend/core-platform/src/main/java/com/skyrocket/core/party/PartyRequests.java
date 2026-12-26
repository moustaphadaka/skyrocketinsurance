package com.skyrocket.core.party;

import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.core.party.Party.Address;
import com.skyrocket.core.party.Party.Organization;
import com.skyrocket.core.party.Party.Person;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Corps des demandes sur les clients et leur validation : toutes les erreurs de forme d'un coup, chacune avec le
 * pointeur JSON du champ fautif (400 {@code VALIDATION_FAILED}). Les natures, finalités et canaux arrivent en texte
 * pour qu'une valeur inconnue soit signalée sur son champ.
 */
public final class PartyRequests {

    private static final Pattern COUNTRY = Pattern.compile("^[A-Z]{2}$");
    private static final Pattern IDENTIFIER_VALUE = Pattern.compile("^[A-Z0-9]{3,40}$");
    private static final Pattern DIVISION = Pattern.compile("^[A-Z]{2}(-[A-Z0-9]+)*$");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final LocalDate EARLIEST_BIRTH = LocalDate.of(1900, 1, 1);

    private PartyRequests() {}

    public record PersonInput(String firstName, String lastName, LocalDate birthDate, String gender) {}

    public record OrganizationInput(String legalName, String legalForm) {}

    public record AddressInput(
            String divisionCode, String line, BigDecimal latitude, BigDecimal longitude, String plusCode) {}

    public record IdentifierInput(String type, String country, String value, LocalDate validUntil) {}

    public record ContactInput(String kind, String value, Boolean primary, Boolean whatsapp) {}

    public record ConsentInput(String purpose, Boolean granted, String channel) {}

    /** Fiche d'un client, telle qu'on la crée ou la remplace. */
    public record PartyInput(
            String kind,
            PersonInput person,
            OrganizationInput organization,
            AddressInput address,
            List<IdentifierInput> identifiers,
            List<ContactInput> contacts,
            String preferredLanguage,
            String preferredChannel) {}

    /** Création : la fiche, les consentements recueillis et les doublons possibles reconnus par l'intermédiaire. */
    public record CreatePartyRequest(
            String kind,
            PersonInput person,
            OrganizationInput organization,
            AddressInput address,
            List<IdentifierInput> identifiers,
            List<ContactInput> contacts,
            String preferredLanguage,
            String preferredChannel,
            List<ConsentInput> consents,
            List<UUID> acknowledgedDuplicates) {

        public static CreatePartyRequest of(PartyInput party, List<ConsentInput> consents, List<UUID> acknowledged) {
            return new CreatePartyRequest(party.kind(), party.person(), party.organization(), party.address(),
                    party.identifiers(), party.contacts(), party.preferredLanguage(), party.preferredChannel(), consents,
                    acknowledged);
        }

        public PartyInput party() {
            return new PartyInput(kind, person, organization, address, identifiers, contacts, preferredLanguage,
                    preferredChannel);
        }
    }

    /** Recherche : texte libre (nom, téléphone ou numéro de pièce) et nature facultative. */
    public record SearchPartiesRequest(String text, String kind) {}

    /** Fiche validée et normalisée, prête à écrire ; {@code createdBy} et les dates restent à fixer. */
    static Party validate(PartyInput input, Violations violations) {
        PartyKind kind = violations.oneOf("/kind", input.kind(), PartyKind.class);
        Person person = null;
        Organization organization = null;
        if (kind == PartyKind.PERSON) {
            person = person(input.person(), violations);
            if (input.organization() != null) {
                violations.add("/organization", "NOT_ALLOWED", "Pas de raison sociale pour une personne physique.",
                        "No legal name for a natural person.");
            }
        } else if (kind == PartyKind.ORGANIZATION) {
            organization = organization(input.organization(), violations);
            if (input.person() != null) {
                violations.add("/person", "NOT_ALLOWED", "Pas d'identité de personne pour une personne morale.",
                        "No personal identity for a legal person.");
            }
        }
        Address address = address(input.address(), violations);
        List<PartyIdentifier> identifiers = identifiers(input.identifiers(), violations);
        List<PartyContact> contacts = contacts(input.contacts(), violations);
        String language = input.preferredLanguage() == null ? "fr" : input.preferredLanguage();
        if (!language.equals("fr") && !language.equals("en")) {
            violations.add("/preferredLanguage", "UNKNOWN_VALUE", "Langue inconnue : " + language + " (attendu : fr, en).",
                    "Unknown language: " + language + " (expected: fr, en).");
        }
        MessageChannel channel = input.preferredChannel() == null ? MessageChannel.WHATSAPP
                : violations.oneOf("/preferredChannel", input.preferredChannel(), MessageChannel.class);
        if (kind == null) {
            return null;
        }
        return new Party(null, kind, person, organization, address, identifiers, contacts, List.of(), language, channel,
                null, null, null, null, 0);
    }

    /** Consentement validé ; {@code prefix} est le pointeur de l'élément ({@code /consents/0} ou vide). */
    static Consent consent(ConsentInput input, String prefix, String recordedBy, Violations violations) {
        ConsentPurpose purpose = violations.oneOf(prefix + "/purpose", input.purpose(), ConsentPurpose.class);
        if (input.granted() == null) {
            violations.required(prefix + "/granted");
        }
        if (input.channel() == null || input.channel().isEmpty()) {
            violations.required(prefix + "/channel");
        } else if (!Consent.CHANNELS.contains(input.channel())) {
            violations.add(prefix + "/channel", "UNKNOWN_VALUE", "Canal inconnu : " + input.channel()
                            + " (attendu : ASSISTED, PAPER, ONLINE).",
                    "Unknown channel: " + input.channel() + " (expected: ASSISTED, PAPER, ONLINE).");
        }
        return purpose == null || input.granted() == null
                ? null
                : new Consent(purpose, input.granted(), input.channel(), null, recordedBy);
    }

    /** Consentements de la création : {@code DATA_PROCESSING} obligatoire, une finalité au plus une fois. */
    static List<Consent> consents(List<ConsentInput> inputs, String recordedBy, Violations violations) {
        List<ConsentInput> all = inputs == null ? List.of() : inputs;
        List<Consent> consents = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < all.size(); i++) {
            ConsentInput input = all.get(i);
            Consent consent = consent(input, "/consents/" + i, recordedBy, violations);
            if (input.purpose() != null && !seen.add(input.purpose())) {
                violations.add("/consents/" + i, "DUPLICATE", "Finalité déjà recueillie : " + input.purpose() + ".",
                        "Purpose already given: " + input.purpose() + ".");
            }
            if (consent != null) {
                consents.add(consent);
            }
        }
        if (!seen.contains(ConsentPurpose.DATA_PROCESSING.name())) {
            violations.add("/consents", "REQUIRED_CONSENT",
                    "Le consentement au traitement des données (DATA_PROCESSING), accordé ou refusé, doit être recueilli.",
                    "Consent to data processing (DATA_PROCESSING), granted or refused, must be collected.");
        }
        return consents;
    }

    private static Person person(PersonInput input, Violations violations) {
        if (input == null) {
            violations.required("/person");
            return null;
        }
        violations.text("/person/firstName", input.firstName(), 100);
        violations.text("/person/lastName", input.lastName(), 100);
        LocalDate birth = input.birthDate();
        if (birth != null && (!birth.isBefore(LocalDate.now()) || birth.isBefore(EARLIEST_BIRTH))) {
            violations.add("/person/birthDate", "OUT_OF_RANGE", "Date de naissance hors de 1900 à hier.",
                    "Birth date outside 1900 to yesterday.");
        }
        if (input.gender() != null && !input.gender().equals("F") && !input.gender().equals("M")) {
            violations.add("/person/gender", "UNKNOWN_VALUE", "Sexe inconnu : " + input.gender() + " (attendu : F, M).",
                    "Unknown gender: " + input.gender() + " (expected: F, M).");
        }
        return new Person(strip(input.firstName()), strip(input.lastName()), birth, input.gender());
    }

    private static Organization organization(OrganizationInput input, Violations violations) {
        if (input == null) {
            violations.required("/organization");
            return null;
        }
        violations.text("/organization/legalName", input.legalName(), 200);
        if (input.legalForm() != null && input.legalForm().strip().length() > 50) {
            violations.add("/organization/legalForm", "TOO_LONG", "Au plus 50 caractères.", "At most 50 characters.");
        }
        String form = input.legalForm() == null || input.legalForm().isBlank() ? null : input.legalForm().strip();
        return new Organization(strip(input.legalName()), form);
    }

    private static Address address(AddressInput input, Violations violations) {
        if (input == null) {
            return null;
        }
        if (input.divisionCode() != null && !DIVISION.matcher(input.divisionCode()).matches()) {
            violations.add("/address/divisionCode", "INVALID_FORMAT", "Division invalide (exemple : GN-C-KAL).",
                    "Invalid division (example: GN-C-KAL).");
        }
        if (input.line() != null && input.line().length() > 300) {
            violations.add("/address/line", "TOO_LONG", "Au plus 300 caractères.", "At most 300 characters.");
        }
        if ((input.latitude() == null) != (input.longitude() == null)) {
            violations.add("/address/longitude", "INCOMPLETE", "Latitude et longitude vont ensemble.",
                    "Latitude and longitude go together.");
        }
        if (input.latitude() != null && input.latitude().abs().compareTo(BigDecimal.valueOf(90)) > 0) {
            violations.add("/address/latitude", "OUT_OF_RANGE", "Latitude entre -90 et 90.", "Latitude between -90 and 90.");
        }
        if (input.longitude() != null && input.longitude().abs().compareTo(BigDecimal.valueOf(180)) > 0) {
            violations.add("/address/longitude", "OUT_OF_RANGE", "Longitude entre -180 et 180.",
                    "Longitude between -180 and 180.");
        }
        if (input.plusCode() != null && input.plusCode().length() > 20) {
            violations.add("/address/plusCode", "TOO_LONG", "Au plus 20 caractères.", "At most 20 characters.");
        }
        String line = input.line() == null || input.line().isBlank() ? null : input.line().strip();
        String plusCode = input.plusCode() == null || input.plusCode().isBlank()
                ? null
                : input.plusCode().strip().toUpperCase(Locale.ROOT);
        if (input.divisionCode() == null && line == null && input.latitude() == null && plusCode == null) {
            return null;
        }
        return new Address(input.divisionCode(), line, input.latitude(), input.longitude(), plusCode);
    }

    private static List<PartyIdentifier> identifiers(List<IdentifierInput> inputs, Violations violations) {
        List<IdentifierInput> all = inputs == null ? List.of() : inputs;
        List<PartyIdentifier> identifiers = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < all.size(); i++) {
            IdentifierInput input = all.get(i);
            String pointer = "/identifiers/" + i;
            if (input.type() == null || input.type().isEmpty()) {
                violations.required(pointer + "/type");
            } else if (!PartyIdentifier.TYPES.contains(input.type())) {
                violations.add(pointer + "/type", "UNKNOWN_VALUE", "Type de pièce inconnu : " + input.type()
                                + " (attendu : " + String.join(", ", PartyIdentifier.TYPES.stream().sorted().toList()) + ").",
                        "Unknown identifier type: " + input.type() + ".");
            }
            violations.matches(pointer + "/country", input.country(), COUNTRY, "GN");
            String value = PartyIdentifier.normalize(input.value());
            if (value == null || value.isEmpty()) {
                violations.required(pointer + "/value");
            } else if (!IDENTIFIER_VALUE.matcher(value).matches()) {
                violations.add(pointer + "/value", "INVALID_FORMAT",
                        "Numéro de pièce invalide : de 3 à 40 lettres ou chiffres.",
                        "Invalid identifier number: 3 to 40 letters or digits.");
            }
            if (!seen.add(input.type() + "|" + input.country() + "|" + value)) {
                violations.add(pointer, "DUPLICATE", "Pièce déjà saisie plus haut.", "Identifier already given above.");
            }
            identifiers.add(new PartyIdentifier(input.type(), input.country(), value, input.validUntil()));
        }
        return identifiers;
    }

    private static List<PartyContact> contacts(List<ContactInput> inputs, Violations violations) {
        List<ContactInput> all = inputs == null ? List.of() : inputs;
        List<ContactKind> kinds = new ArrayList<>();
        Set<ContactKind> withPrimary = EnumSet.noneOf(ContactKind.class);
        List<String> values = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            ContactInput input = all.get(i);
            String pointer = "/contacts/" + i;
            ContactKind kind = violations.oneOf(pointer + "/kind", input.kind(), ContactKind.class);
            kinds.add(kind);
            String value = null;
            if (input.value() == null || input.value().isBlank()) {
                violations.required(pointer + "/value");
            } else if (kind == ContactKind.PHONE) {
                value = PhoneNumbers.normalize(input.value(), PartyRepository.DEFAULT_COUNTRY).orElse(null);
                if (value == null) {
                    violations.add(pointer + "/value", "INVALID_FORMAT",
                            "Numéro de téléphone invalide (exemple : +224 622 12 34 56).",
                            "Invalid phone number (example: +224 622 12 34 56).");
                }
            } else if (kind == ContactKind.EMAIL) {
                value = input.value().strip().toLowerCase(Locale.ROOT);
                if (!EMAIL.matcher(value).matches() || value.length() > 254) {
                    violations.add(pointer + "/value", "INVALID_FORMAT",
                            "Adresse électronique invalide (exemple : nom@exemple.gn).",
                            "Invalid email address (example: name@example.gn).");
                }
            }
            if (kind == ContactKind.EMAIL && Boolean.TRUE.equals(input.whatsapp())) {
                violations.add(pointer + "/whatsapp", "NOT_ALLOWED", "WhatsApp ne vaut que pour un téléphone.",
                        "WhatsApp only applies to a phone.");
            }
            if (Boolean.TRUE.equals(input.primary()) && kind != null && !withPrimary.add(kind)) {
                violations.add(pointer + "/primary", "DUPLICATE", "Un seul contact principal par nature.",
                        "Only one primary contact per kind.");
            }
            values.add(value);
        }
        if (!kinds.contains(ContactKind.PHONE)) {
            violations.add("/contacts", "REQUIRED_PHONE", "Un numéro de téléphone au moins.", "At least one phone number.");
        }
        List<PartyContact> contacts = new ArrayList<>();
        Set<ContactKind> primaryGiven = EnumSet.noneOf(ContactKind.class);
        for (int i = 0; i < all.size(); i++) {
            ContactKind kind = kinds.get(i);
            if (kind == null || values.get(i) == null) {
                continue;
            }
            // Sans contact principal désigné pour une nature, le premier de cette nature le devient.
            boolean primary = withPrimary.contains(kind)
                    ? Boolean.TRUE.equals(all.get(i).primary())
                    : primaryGiven.add(kind);
            contacts.add(new PartyContact(kind, values.get(i), primary,
                    kind == ContactKind.PHONE && Boolean.TRUE.equals(all.get(i).whatsapp())));
        }
        return contacts;
    }

    private static String strip(String value) {
        return value == null ? null : value.strip();
    }

    /** Erreurs de forme, dans l'ordre des champs, levées ensemble. */
    static final class Violations {

        private final List<FieldViolation> list = new ArrayList<>();

        boolean isEmpty() {
            return list.isEmpty();
        }

        void add(String pointer, String code, String fr, String en) {
            list.add(new FieldViolation(pointer, code, LocalizedMessage.of(fr, en)));
        }

        void required(String pointer) {
            add(pointer, "REQUIRED", "Champ obligatoire.", "Required field.");
        }

        void text(String pointer, String value, int max) {
            if (value == null || value.isBlank()) {
                required(pointer);
            } else if (value.strip().length() > max) {
                add(pointer, "TOO_LONG", "Au plus " + max + " caractères.", "At most " + max + " characters.");
            }
        }

        void matches(String pointer, String value, Pattern pattern, String example) {
            if (value == null || value.isEmpty()) {
                required(pointer);
            } else if (!pattern.matcher(value).matches()) {
                add(pointer, "INVALID_FORMAT", "Format invalide : « " + value + " » (exemple : " + example + ").",
                        "Invalid format: \"" + value + "\" (example: " + example + ").");
            }
        }

        <E extends Enum<E>> E oneOf(String pointer, String value, Class<E> type) {
            if (value == null || value.isEmpty()) {
                required(pointer);
                return null;
            }
            for (E constant : type.getEnumConstants()) {
                if (constant.name().equals(value)) {
                    return constant;
                }
            }
            String allowed = String.join(", ", Arrays.stream(type.getEnumConstants()).map(Enum::name).toList());
            add(pointer, "UNKNOWN_VALUE", "Valeur inconnue : " + value + " (attendu : " + allowed + ").",
                    "Unknown value: " + value + " (expected: " + allowed + ").");
            return null;
        }

        void throwIfAny() {
            if (!list.isEmpty()) {
                throw new BusinessException(ErrorCode.VALIDATION_FAILED, LocalizedMessage.of(
                                "La demande est invalide (" + list.size() + " erreur(s)) : voir errors.",
                                "The request is invalid (" + list.size() + " error(s)): see errors."),
                        List.copyOf(list), List.of());
            }
        }
    }
}
