package com.skyrocket.core.party;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.common.web.Link;
import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.core.messaging.MessageHistory;
import com.skyrocket.core.messaging.MessageStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Représentations JSON des clients (contrat {@code party.yaml}). */
final class PartyViews {

    static final String PARTIES = "/api/v1/parties";

    private PartyViews() {}

    static String party(UUID id) {
        return PARTIES + "/" + id;
    }

    record Items<T>(List<T> items, Map<String, Link> _links) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SummaryView(
            UUID id,
            PartyKind kind,
            String displayName,
            String primaryPhone,
            LocalDate birthDate,
            KycLevel kycLevel,
            double score,
            List<MatchReason> matchedOn,
            Map<String, Link> _links) {

        static SummaryView of(PartyMatch match) {
            return new SummaryView(match.id(), match.kind(), match.displayName(), match.primaryPhone(), match.birthDate(),
                    match.kycLevel(), match.score(),
                    match.reasons().stream().sorted(Comparator.naturalOrder()).toList(),
                    Map.of("self", new Link(party(match.id()))));
        }
    }

    static Items<SummaryView> items(List<PartyMatch> matches, String self) {
        return new Items<>(matches.stream().map(SummaryView::of).toList(), Map.of("self", new Link(self)));
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PersonView(String firstName, String lastName, LocalDate birthDate, String gender) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record OrganizationView(String legalName, String legalForm) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record AddressView(String divisionCode, String line, BigDecimal latitude, BigDecimal longitude, String plusCode) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record IdentifierView(String type, String country, String value, LocalDate validUntil) {}

    record ContactView(ContactKind kind, String value, boolean primary, boolean whatsapp) {}

    record ConsentView(ConsentPurpose purpose, boolean granted, String channel, Instant recordedAt, String recordedBy) {
        static ConsentView of(Consent consent) {
            return new ConsentView(consent.purpose(), consent.granted(), consent.channel(), consent.recordedAt(),
                    consent.recordedBy());
        }
    }

    /** Dernier consentement par finalité ({@code current}) et historique complet, du plus ancien au plus récent. */
    record ConsentsView(List<ConsentView> current, List<ConsentView> history) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PartyView(
            UUID id,
            PartyKind kind,
            String displayName,
            PersonView person,
            OrganizationView organization,
            AddressView address,
            List<IdentifierView> identifiers,
            List<ContactView> contacts,
            ConsentsView consents,
            KycLevel kycLevel,
            String preferredLanguage,
            MessageChannel preferredChannel,
            Instant createdAt,
            String createdBy,
            Instant updatedAt,
            String updatedBy,
            Map<String, Link> _links) {

        static PartyView of(Party party) {
            Party.Person person = party.person();
            Party.Organization organization = party.organization();
            Party.Address address = party.address();
            String self = party(party.id());
            Map<String, Link> links = new LinkedHashMap<>();
            links.put("self", new Link(self));
            links.put("consents", new Link(self + "/consents"));
            links.put("messages", new Link(self + "/messages"));
            return new PartyView(
                    party.id(),
                    party.kind(),
                    party.displayName(),
                    person == null
                            ? null
                            : new PersonView(person.firstName(), person.lastName(), person.birthDate(), person.gender()),
                    organization == null ? null : new OrganizationView(organization.legalName(), organization.legalForm()),
                    address == null
                            ? null
                            : new AddressView(address.divisionCode(), address.line(), address.latitude(),
                                    address.longitude(), address.plusCode()),
                    party.identifiers().stream()
                            .map(id -> new IdentifierView(id.type(), id.country(), id.value(), id.validUntil()))
                            .toList(),
                    party.contacts().stream()
                            .map(c -> new ContactView(c.kind(), c.value(), c.primary(), c.whatsapp()))
                            .toList(),
                    new ConsentsView(
                            party.currentConsents().values().stream().map(ConsentView::of).toList(),
                            party.consents().stream().map(ConsentView::of).toList()),
                    party.kycLevel(LocalDate.now()),
                    party.preferredLanguage(),
                    party.preferredChannel(),
                    party.createdAt(),
                    party.createdBy(),
                    party.updatedAt(),
                    party.updatedBy(),
                    links);
        }
    }

    /** Message envoyé au client : numéro masqué sauf ses quatre derniers chiffres, texte absent une fois expurgé. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record MessageView(
            UUID id,
            MessageChannel channel,
            String template,
            String purpose,
            UUID subjectId,
            MessageStatus status,
            String recipient,
            String text,
            Instant createdAt,
            Instant sentAt,
            Instant deliveredAt,
            Instant readAt,
            Instant failedAt,
            String error,
            UUID fallbackOf) {

        static MessageView of(MessageHistory.Entry entry) {
            return new MessageView(entry.id(), entry.channel(), entry.template(), entry.purpose(), entry.subjectId(),
                    entry.status(), masked(entry.recipient()), entry.text(), entry.createdAt(), entry.sentAt(),
                    entry.deliveredAt(), entry.readAt(), entry.failedAt(), entry.error(), entry.fallbackOf());
        }

        /** « •••••••••3456 » : seuls les quatre derniers caractères du numéro restent lisibles. */
        static String masked(String recipient) {
            if (recipient == null || recipient.length() <= 4) {
                return recipient;
            }
            return "•".repeat(recipient.length() - 4) + recipient.substring(recipient.length() - 4);
        }
    }
}
