package com.skyrocket.core.party;

import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.messaging.MessageHistory;
import com.skyrocket.core.party.PartyRequests.ConsentInput;
import com.skyrocket.core.party.PartyRequests.CreatePartyRequest;
import com.skyrocket.core.party.PartyRequests.PartyInput;
import com.skyrocket.core.party.PartyRequests.Violations;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongConsumer;
import java.util.stream.Collectors;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Clients (§5.1 étape 1) : recherche, contrôle des doublons, création, modification et consentements. Ouvert aux
 * rôles de la souscription ({@code UNDERWRITER}, {@code BROKER}) et à l'administrateur du locataire.
 */
@Service
public class PartyService {

    static final String[] ROLES = {"UNDERWRITER", "BROKER", "TENANT_ADMIN"};

    /** Résultats rendus par une recherche. */
    static final int SEARCH_LIMIT = 20;

    private final PartyRepository parties;
    private final AuditTrail audit;

    private final MessageHistory history;

    PartyService(PartyRepository parties, AuditTrail audit, MessageHistory history) {
        this.parties = parties;
        this.audit = audit;
        this.history = history;
    }

    @Transactional(readOnly = true)
    public List<PartyMatch> search(Actor actor, String text, String kind) {
        actor.requireAnyRole(ROLES);
        TenantContext.require();
        Violations violations = new Violations();
        String query = text == null ? "" : text.strip();
        if (query.length() < 2 || query.length() > 100) {
            violations.add("/text", "OUT_OF_RANGE", "De 2 à 100 caractères.", "2 to 100 characters.");
        }
        PartyKind partyKind = kind == null ? null : violations.oneOf("/kind", kind, PartyKind.class);
        violations.throwIfAny();
        return parties.search(query, partyKind, SEARCH_LIMIT);
    }

    @Transactional(readOnly = true)
    public List<PartyMatch> duplicates(Actor actor, PartyInput input) {
        actor.requireAnyRole(ROLES);
        TenantContext.require();
        Violations violations = new Violations();
        Party candidate = PartyRequests.validate(input, violations);
        violations.throwIfAny();
        return parties.duplicates(candidate);
    }

    @Transactional
    public Party create(Actor actor, CreatePartyRequest request) {
        actor.requireAnyRole(ROLES);
        TenantContext.require();
        Violations violations = new Violations();
        Party candidate = PartyRequests.validate(request.party(), violations);
        List<Consent> consents = PartyRequests.consents(request.consents(), actor.username(), violations);
        violations.throwIfAny();
        requireFreeIdentifiers(candidate, null);
        List<UUID> acknowledged = request.acknowledgedDuplicates() == null ? List.of() : request.acknowledgedDuplicates();
        List<PartyMatch> unacknowledged = parties.duplicates(candidate).stream()
                .filter(match -> !acknowledged.contains(match.id()))
                .toList();
        if (!unacknowledged.isEmpty()) {
            throw duplicateSuspected(unacknowledged);
        }
        Party created = parties.insert(new Party(null, candidate.kind(), candidate.person(), candidate.organization(),
                candidate.address(), candidate.identifiers(), candidate.contacts(), consents,
                candidate.preferredLanguage(), candidate.preferredChannel(), null, actor.username(), null, null, 0));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("kind", created.kind().name());
        details.put("kycLevel", created.kycLevel(LocalDate.now()).name());
        details.put("consents", consentDetails(created));
        if (!acknowledged.isEmpty()) {
            details.put("acknowledgedDuplicates", acknowledged.stream().map(UUID::toString).toList());
        }
        audit.record(new AuditRecord("party.created", "PARTY", created.id(), created.displayName(), actor, details));
        return created;
    }

    /**
     * Fiche du client à qui écrire, lue pour une notification de l'assureur, sans acteur ni contrôle de rôle (usage
     * interne : jamais exposé par l'API) ; vide si le client n'existe pas dans le locataire courant.
     */
    @Transactional(readOnly = true)
    public Optional<Party> recipient(UUID id) {
        TenantContext.require();
        return parties.find(id);
    }

    /**
     * Clients du locataire courant dont le téléphone principal est ce numéro E.164, du plus ancien au plus récent :
     * ceux d'un client connecté à l'espace client par ce numéro. Sans contrôle de rôle (appel interne).
     */
    @Transactional(readOnly = true)
    public List<Party> byPrimaryPhone(String phone) {
        TenantContext.require();
        return parties.withPhone(phone).stream()
                .map(parties::find)
                .flatMap(Optional::stream)
                .filter(party -> phone.equals(party.primaryPhone()))
                .toList();
    }

    @Transactional(readOnly = true)
    public Party find(Actor actor, UUID id) {
        actor.requireAnyRole(ROLES);
        TenantContext.require();
        return existing(id);
    }

    /**
     * Messages envoyés au client, du plus récent au plus ancien : mêmes droits que la lecture de la fiche (404 pour un
     * client inconnu ou d'un autre locataire) ; {@code max} messages au plus, plus anciens que {@code before}.
     */
    @Transactional(readOnly = true)
    public List<MessageHistory.Entry> messages(Actor actor, UUID id, UUID before, int max) {
        find(actor, id);
        return history.forParty(id, before, max);
    }

    /** Résumés (nom, téléphone principal, KYC) des clients demandés du locataire, par identifiant. */
    @Transactional(readOnly = true)
    public Map<UUID, PartyMatch> summaries(Actor actor, java.util.Collection<UUID> ids) {
        actor.requireAnyRole(ROLES);
        TenantContext.require();
        Map<UUID, PartyMatch> summaries = new LinkedHashMap<>();
        parties.summaries(Set.copyOf(ids)).forEach(summary -> summaries.put(summary.id(), summary));
        return summaries;
    }

    @Transactional
    public Party update(Actor actor, UUID id, PartyInput input, LongConsumer precondition) {
        actor.requireAnyRole(ROLES);
        TenantContext.require();
        Party current = existing(id);
        precondition.accept(current.version());
        Violations violations = new Violations();
        Party candidate = PartyRequests.validate(input, violations);
        if (candidate != null && candidate.kind() != current.kind()) {
            violations.add("/kind", "NOT_ALLOWED", "La nature d'un client ne change pas.", "A client's kind cannot change.");
        }
        violations.throwIfAny();
        requireFreeIdentifiers(candidate, id);
        Party updated;
        try {
            updated = parties.update(new Party(id, candidate.kind(), candidate.person(), candidate.organization(),
                    candidate.address(), candidate.identifiers(), candidate.contacts(), List.of(),
                    candidate.preferredLanguage(), candidate.preferredChannel(), current.createdAt(),
                    current.createdBy(), null, actor.username(),
                    current.version()), current.version());
        } catch (OptimisticLockingFailureException concurrent) {
            throw changedMeanwhile(current);
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("changed", changes(current, updated));
        details.put("kycLevel", updated.kycLevel(LocalDate.now()).name());
        audit.record(new AuditRecord("party.updated", "PARTY", id, updated.displayName(), actor, details));
        return updated;
    }

    @Transactional
    public Party addConsent(Actor actor, UUID id, ConsentInput input, LongConsumer precondition) {
        actor.requireAnyRole(ROLES);
        TenantContext.require();
        Party current = existing(id);
        precondition.accept(current.version());
        Violations violations = new Violations();
        Consent consent = PartyRequests.consent(input, "", actor.username(), violations);
        violations.throwIfAny();
        Party updated;
        try {
            updated = parties.appendConsent(id, consent, current.version());
        } catch (OptimisticLockingFailureException concurrent) {
            throw changedMeanwhile(current);
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("purpose", consent.purpose().name());
        details.put("granted", consent.granted());
        details.put("channel", consent.channel());
        audit.record(new AuditRecord("party.consent_recorded", "PARTY", id, updated.displayName(), actor, details));
        return updated;
    }

    private Party existing(UUID id) {
        return parties.find(id).orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, LocalizedMessage.of(
                "Aucun client " + id + " dans votre locataire.", "No client " + id + " in your tenant.")));
    }

    /** 409 si une pièce du client est déjà celle d'un autre client ({@code self} excepté). */
    private void requireFreeIdentifiers(Party candidate, UUID self) {
        for (PartyIdentifier identifier : candidate.identifiers()) {
            parties.identifierOwner(identifier.type(), identifier.country(), identifier.value())
                    .filter(owner -> !owner.equals(self))
                    .ifPresent(owner -> {
                        String name = parties.find(owner).map(Party::displayName).orElse(owner.toString());
                        String piece = identifier.type() + " " + identifier.value() + " (" + identifier.country() + ")";
                        throw new BusinessException(ErrorCode.RESOURCE_ALREADY_EXISTS, LocalizedMessage.of(
                                "La pièce " + piece + " est déjà celle du client " + name + ".",
                                "Identifier " + piece + " already belongs to client " + name + "."));
                    });
        }
    }

    private static BusinessException duplicateSuspected(List<PartyMatch> matches) {
        String fr = matches.stream()
                .map(match -> match.displayName() + " (" + Objects.requireNonNullElse(match.primaryPhone(), "sans téléphone")
                        + " ; " + reasons(match, true) + ")")
                .collect(Collectors.joining(", "));
        String en = matches.stream()
                .map(match -> match.displayName() + " (" + Objects.requireNonNullElse(match.primaryPhone(), "no phone")
                        + "; " + reasons(match, false) + ")")
                .collect(Collectors.joining(", "));
        return new BusinessException(ErrorCode.PARTY_DUPLICATE_SUSPECTED, LocalizedMessage.of(
                "Ce client existe peut-être déjà : " + fr + ". Ouvrez la fiche existante, ou reconnaissez chaque"
                        + " candidat dans acknowledgedDuplicates pour créer quand même.",
                "This client may already exist: " + en + ". Open the existing record, or acknowledge each candidate"
                        + " in acknowledgedDuplicates to create it anyway."));
    }

    private static String reasons(PartyMatch match, boolean french) {
        List<String> labels = new ArrayList<>();
        for (MatchReason reason : MatchReason.values()) {
            if (match.reasons().contains(reason)) {
                labels.add(switch (reason) {
                    case PHONE -> french ? "même téléphone" : "same phone";
                    case IDENTIFIER -> french ? "même pièce" : "same identifier";
                    case NAME -> french ? "nom proche" : "similar name";
                    case PHONETIC -> french ? "nom qui se prononce pareil" : "name that sounds alike";
                    case BIRTH_DATE -> french ? "même date de naissance" : "same birth date";
                });
            }
        }
        return String.join(", ", labels);
    }

    private static Map<String, Object> consentDetails(Party party) {
        Map<String, Object> consents = new LinkedHashMap<>();
        party.currentConsents().forEach((purpose, consent) -> consents.put(purpose.name(), consent.granted()));
        return consents;
    }

    /** Noms des blocs changés, sans leurs valeurs (données personnelles hors du journal). */
    private static List<String> changes(Party before, Party after) {
        List<String> changed = new ArrayList<>();
        if (!Objects.equals(before.person(), after.person())) {
            changed.add("person");
        }
        if (!Objects.equals(before.organization(), after.organization())) {
            changed.add("organization");
        }
        if (!Objects.equals(before.address(), after.address())) {
            changed.add("address");
        }
        if (!before.identifiers().equals(after.identifiers())) {
            changed.add("identifiers");
        }
        if (!before.contacts().equals(after.contacts())) {
            changed.add("contacts");
        }
        if (!before.preferredLanguage().equals(after.preferredLanguage())) {
            changed.add("preferredLanguage");
        }
        if (before.preferredChannel() != after.preferredChannel()) {
            changed.add("preferredChannel");
        }
        return changed;
    }

    private static BusinessException changedMeanwhile(Party current) {
        return new BusinessException(ErrorCode.PRECONDITION_FAILED, LocalizedMessage.of(
                "Le client " + current.displayName() + " a été modifié entre-temps : relisez la fiche.",
                "Client " + current.displayName() + " changed in the meantime: read the record again."));
    }
}
