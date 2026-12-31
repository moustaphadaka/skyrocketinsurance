package com.skyrocket.core.quote;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.skyrocket.core.product.LocalizedText;
import com.skyrocket.core.product.SalePrice;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * Révision d'un devis (§5.2) : numéro et révision, client, version de produit, saisie du risque (variables et
 * réponses au questionnaire), date d'effet, état stocké, prix figé à la tarification (nul en brouillon, règles
 * déclenchées comprises), validité et émission, révision qui la remplace, renvoi et décision de l'arbitre, déclaration
 * archivée à l'émission.
 */
public record Quote(
        UUID id,
        String number,
        int revision,
        UUID partyId,
        String productCode,
        String versionNumber,
        String plan,
        List<String> options,
        Map<String, JsonNode> inputs,
        Map<String, JsonNode> answers,
        LocalDate effectiveDate,
        QuoteStatus status,
        SalePrice price,
        LocalDate validUntil,
        Instant issuedAt,
        String issuedBy,
        UUID supersededBy,
        Instant createdAt,
        String createdBy,
        Instant updatedAt,
        String updatedBy,
        long version,
        Referral referral,
        Declaration declaration,
        Acceptance acceptance,
        Transfer transfer,
        Binding binding,
        Instant capturedOfflineAt) {

    public Quote {
        options = List.copyOf(options);
        inputs = Map.copyOf(inputs);
        answers = answers == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(answers));
    }

    /**
     * Déclaration archivée à l'émission : questions posées et répondues, dans l'ordre d'affichage, avec leur libellé
     * exact dans les deux langues ; sans questionnaire, les variables de l'offre.
     */
    public record Declaration(Instant declaredAt, List<DeclaredAnswer> answers) {

        public Declaration {
            answers = List.copyOf(answers);
        }
    }

    /**
     * Réponse déclarée : code de la question (ou de la variable), nature de l'étape (NEED, RISK, SALE), libellé,
     * réponse, libellé de l'option choisie (liste) et portée contractuelle.
     */
    public record DeclaredAnswer(
            String code, String purpose, LocalizedText label, JsonNode answer, LocalizedText answerLabel,
            boolean contractual) {}

    /**
     * Renvoi pour arbitrage : niveau de délégation demandé (1 à 3) et, une fois décidé, l'arbitre, le moment et son
     * commentaire (motif obligatoire d'un refus).
     */
    /**
     * Acceptation du client : par code à usage unique (canal et numéro du code, envoi du code, saisie du bon code et
     * auteur de la saisie, l'intermédiaire qui recueille le code dicté par le client), ou par un administrateur au nom
     * du client (ADR-0049) : pas de code, l'administrateur en auteur et son motif.
     */
    public record Acceptance(String channel, String recipient, Instant codeSentAt, Instant acceptedAt, String acceptedBy,
            String onBehalfReason) {

        /** Vrai si un administrateur a accepté au nom du client, sans code saisi par le client. */
        public boolean onBehalf() {
            return onBehalfReason != null;
        }
    }

    /**
     * Transmission du devis accepté à l'agent (§5.1 étape 9) : auteur, date et mot du courtier, échanges de compléments
     * dans l'ordre, prise en charge par un agent ou refus motivé.
     */
    public record Transfer(
            Instant transferredAt,
            String transferredBy,
            String comment,
            List<Exchange> exchanges,
            Instant claimedAt,
            String claimedBy,
            Instant rejectedAt,
            String rejectedBy,
            String reason) {

        public Transfer {
            exchanges = exchanges == null ? List.of() : List.copyOf(exchanges);
        }

        /** Transmission ouverte, sans échange. */
        public static Transfer start(Instant at, String by, String comment) {
            return new Transfer(at, by, comment, List.of(), null, null, null, null, null);
        }

        /** Un complément est demandé tant que le dernier échange est une demande de l'agent. */
        @JsonIgnore
        public boolean complementRequested() {
            return !exchanges.isEmpty() && Exchange.REQUEST.equals(exchanges.getLast().kind());
        }

        /** Avec un échange de plus. */
        public Transfer with(Exchange exchange) {
            List<Exchange> next = new ArrayList<>(exchanges);
            next.add(exchange);
            return new Transfer(transferredAt, transferredBy, comment, next, claimedAt, claimedBy, rejectedAt,
                    rejectedBy, reason);
        }

        /** Pris en charge par l'agent {@code by}. */
        public Transfer claimed(Instant at, String by) {
            return new Transfer(transferredAt, transferredBy, comment, exchanges, at, by, rejectedAt, rejectedBy, reason);
        }

        /** Refusé par l'agent {@code by} avec son motif. */
        public Transfer rejected(Instant at, String by, String motive) {
            return new Transfer(transferredAt, transferredBy, comment, exchanges, claimedAt, claimedBy, at, by, motive);
        }

        /**
         * Échange : {@code REQUEST} de l'agent ou {@code RESPONSE} du courtier, date, auteur et message.
         */
        public record Exchange(String kind, Instant at, String by, String message) {

            public static final String REQUEST = "REQUEST";
            public static final String RESPONSE = "RESPONSE";
        }
    }

    /**
     * Conversion en contrat (§5.1 étape 11) : identifiant et numéro du contrat émis, moment et auteur de l'émission.
     */
    public record Binding(UUID policyId, String policyNumber, Instant boundAt, String boundBy) {}

    public record Referral(int level, String decidedBy, Instant decidedAt, String comment) {

        /** L'arbitre a décidé (accord ou refus). */
        public boolean decided() {
            return decidedBy != null;
        }
    }

    /** Brouillon neuf, à insérer. */
    public static Quote draft(
            String number,
            int revision,
            UUID partyId,
            String productCode,
            String versionNumber,
            String plan,
            List<String> options,
            Map<String, JsonNode> inputs,
            Map<String, JsonNode> answers,
            LocalDate effectiveDate,
            String createdBy) {
        return new Quote(null, number, revision, partyId, productCode, versionNumber, plan, options, inputs, answers,
                effectiveDate, QuoteStatus.DRAFT, null, null, null, null, null, null, createdBy, null, null, 0, null,
                null, null, null, null, null);
    }

    /** Brouillon neuf saisi par variables, sans réponses. */
    public static Quote draft(
            String number,
            int revision,
            UUID partyId,
            String productCode,
            String versionNumber,
            String plan,
            List<String> options,
            Map<String, JsonNode> inputs,
            LocalDate effectiveDate,
            String createdBy) {
        return draft(number, revision, partyId, productCode, versionNumber, plan, options, inputs, Map.of(),
                effectiveDate, createdBy);
    }

    /** Le même brouillon, saisi hors ligne à l'heure donnée sur l'appareil (null : saisi en ligne). */
    public Quote capturedOffline(Instant at) {
        return new Quote(id, number, revision, partyId, productCode, versionNumber, plan, options, inputs, answers,
                effectiveDate, status, price, validUntil, issuedAt, issuedBy, supersededBy, createdAt, createdBy,
                updatedAt, updatedBy, version, referral, declaration, acceptance, transfer, binding, at);
    }

    /** « DEV-2027-000001 R1 ». */
    public String reference() {
        return number + " R" + revision;
    }

    /** Prime TTC du prix figé, nulle sans prix. */
    public BigDecimal total() {
        return price == null ? null : price.invoice().total();
    }

    /** Règles de souscription déclenchées à la dernière tarification ; vide sans prix. */
    public List<SalePrice.SaleRule> rules() {
        return price == null ? List.of() : price.rules();
    }

    /** Refusé par un arbitre (et non par une règle d'exclusion) : le devis est terminé. */
    public boolean declinedByArbitrator() {
        return status == QuoteStatus.DECLINED && referral != null && referral.decided();
    }

    /** Dossier transmis refusé par l'agent : le devis est terminé. */
    public boolean transferRejected() {
        return status == QuoteStatus.DECLINED && transfer != null && transfer.rejectedBy() != null;
    }

    /** Renvoi accordé à un niveau au moins égal à {@code level} : la saisie jugée n'a pas à être renvoyée à nouveau. */
    public boolean referralApprovedFor(int level) {
        return status == QuoteStatus.PRICED && referral != null && referral.decided() && referral.level() >= level;
    }

    /** État lu à la date donnée : un devis émis ou accepté dont la validité est passée est {@code EXPIRED}. */
    public QuoteStatus effectiveStatus(LocalDate today) {
        return (status == QuoteStatus.ISSUED || status == QuoteStatus.ACCEPTED) && validUntil != null
                        && validUntil.isBefore(today)
                ? QuoteStatus.EXPIRED
                : status;
    }

    /** Nouvelle saisie du risque : retour au brouillon, prix et renvoi effacés. */
    public Quote withRisk(String newPlan, List<String> newOptions, Map<String, JsonNode> newInputs,
            Map<String, JsonNode> newAnswers, LocalDate newEffect, String by) {
        return new Quote(id, number, revision, partyId, productCode, versionNumber, newPlan, newOptions, newInputs,
                newAnswers, newEffect, QuoteStatus.DRAFT, null, null, null, null, null, createdAt, createdBy, null, by,
                version, null, null, null, null, binding, capturedOfflineAt);
    }

    /** Nouvelle saisie du risque par variables, sans réponses. */
    public Quote withRisk(String newPlan, List<String> newOptions, Map<String, JsonNode> newInputs, LocalDate newEffect,
            String by) {
        return withRisk(newPlan, newOptions, newInputs, Map.of(), newEffect, by);
    }

    /** Prix figé : {@code PRICED} ; un renvoi déjà accordé est conservé. */
    public Quote priced(SalePrice newPrice, String by) {
        return new Quote(id, number, revision, partyId, productCode, versionNumber, plan, options, inputs, answers,
                effectiveDate,
                QuoteStatus.PRICED, newPrice, null, null, null, null, createdAt, createdBy, null, by, version, referral,
                declaration, acceptance, transfer, binding, capturedOfflineAt);
    }

    /** Prix figé en attente d'arbitrage au niveau {@code level} : {@code REFERRED}. */
    public Quote referred(SalePrice newPrice, int level, String by) {
        return new Quote(id, number, revision, partyId, productCode, versionNumber, plan, options, inputs, answers,
                effectiveDate,
                QuoteStatus.REFERRED, newPrice, null, null, null, null, createdAt, createdBy, null, by, version,
                new Referral(level, null, null, null), null, acceptance, null, binding, capturedOfflineAt);
    }

    /** Prix figé refusé par une règle d'exclusion : {@code DECLINED}, sans renvoi. */
    public Quote declined(SalePrice newPrice, String by) {
        return new Quote(id, number, revision, partyId, productCode, versionNumber, plan, options, inputs, answers,
                effectiveDate,
                QuoteStatus.DECLINED, newPrice, null, null, null, null, createdAt, createdBy, null, by, version, null,
                declaration, acceptance, transfer, binding, capturedOfflineAt);
    }

    /** Renvoi accordé par {@code arbitrator} : {@code PRICED}, émettable. */
    public Quote approved(String arbitrator, Instant at, String comment) {
        return new Quote(id, number, revision, partyId, productCode, versionNumber, plan, options, inputs, answers,
                effectiveDate,
                QuoteStatus.PRICED, price, null, null, null, null, createdAt, createdBy, null, arbitrator, version,
                new Referral(referral.level(), arbitrator, at, comment), declaration, acceptance, transfer, binding, capturedOfflineAt);
    }

    /** Renvoi refusé par {@code arbitrator} avec son motif : {@code DECLINED}, définitif. */
    public Quote rejected(String arbitrator, Instant at, String comment) {
        return new Quote(id, number, revision, partyId, productCode, versionNumber, plan, options, inputs, answers,
                effectiveDate,
                QuoteStatus.DECLINED, price, null, null, null, null, createdAt, createdBy, null, arbitrator, version,
                new Referral(referral.level(), arbitrator, at, comment), declaration, acceptance, transfer, binding, capturedOfflineAt);
    }

    /** Émis jusqu'à la date de validité incluse, avec la déclaration archivée. */
    public Quote issued(LocalDate until, Instant at, String by, Declaration newDeclaration) {
        return new Quote(id, number, revision, partyId, productCode, versionNumber, plan, options, inputs, answers,
                effectiveDate, QuoteStatus.ISSUED, price, until, at, by, null, createdAt, createdBy, null, by, version,
                referral, newDeclaration, acceptance, transfer, binding, capturedOfflineAt);
    }

    /** Touché par {@code by} sans autre changement : la nouvelle version signale un fait nouveau (code envoyé). */
    public Quote touched(String by) {
        return new Quote(id, number, revision, partyId, productCode, versionNumber, plan, options, inputs, answers,
                effectiveDate, status, price, validUntil, issuedAt, issuedBy, supersededBy, createdAt, createdBy, null,
                by, version, referral, declaration, acceptance, transfer, binding, capturedOfflineAt);
    }

    /** Accepté par le client, avec la trace de l'acceptation ; la validité reste celle de l'émission. */
    public Quote accepted(Acceptance newAcceptance, String by) {
        return new Quote(id, number, revision, partyId, productCode, versionNumber, plan, options, inputs, answers,
                effectiveDate, QuoteStatus.ACCEPTED, price, validUntil, issuedAt, issuedBy, null, createdAt, createdBy,
                null, by, version, referral, declaration, newAcceptance, transfer, binding, capturedOfflineAt);
    }

    /** Transmis à l'agent ({@code TRANSFERRED}), ou toujours transmis avec un échange de plus. */
    public Quote transferred(Transfer newTransfer, String by) {
        return withTransfer(QuoteStatus.TRANSFERRED, newTransfer, by);
    }

    /** Pris en charge par l'agent : prêt à émettre ({@code READY_TO_BIND}). */
    public Quote transferClaimed(Transfer newTransfer, String by) {
        return withTransfer(QuoteStatus.READY_TO_BIND, newTransfer, by);
    }

    /** Contrôle final de l'agent qui travaille seul : le devis accepté est prêt à émettre ({@code READY_TO_BIND}). */
    public Quote finalChecked(String by) {
        return withTransfer(QuoteStatus.READY_TO_BIND, transfer, by);
    }

    /** Dossier refusé par l'agent : {@code DECLINED}, définitif. */
    public Quote transferRejected(Transfer newTransfer, String by) {
        return withTransfer(QuoteStatus.DECLINED, newTransfer, by);
    }

    private Quote withTransfer(QuoteStatus newStatus, Transfer newTransfer, String by) {
        return new Quote(id, number, revision, partyId, productCode, versionNumber, plan, options, inputs, answers,
                effectiveDate, newStatus, price, validUntil, issuedAt, issuedBy, null, createdAt, createdBy, null, by,
                version, referral, declaration, acceptance, newTransfer, binding, capturedOfflineAt);
    }

    /** Converti en contrat ({@code BOUND}), définitif. */
    public Quote bound(Binding newBinding, String by) {
        return new Quote(id, number, revision, partyId, productCode, versionNumber, plan, options, inputs, answers,
                effectiveDate, QuoteStatus.BOUND, price, validUntil, issuedAt, issuedBy, null, createdAt, createdBy,
                null, by, version, referral, declaration, acceptance, transfer, newBinding, capturedOfflineAt);
    }

    /** Remplacé par la révision {@code next}. */
    public Quote superseded(UUID next, String by) {
        return new Quote(id, number, revision, partyId, productCode, versionNumber, plan, options, inputs, answers,
                effectiveDate,
                QuoteStatus.SUPERSEDED, price, validUntil, issuedAt, issuedBy, next, createdAt, createdBy, null, by,
                version, referral, declaration, acceptance, transfer, binding, capturedOfflineAt);
    }

    /** Abandonné. */
    public Quote cancelled(String by) {
        return new Quote(id, number, revision, partyId, productCode, versionNumber, plan, options, inputs, answers,
                effectiveDate,
                QuoteStatus.CANCELLED, price, validUntil, issuedAt, issuedBy, supersededBy, createdAt, createdBy, null,
                by, version, referral, declaration, acceptance, transfer, binding, capturedOfflineAt);
    }

    /**
     * Révision suivante, en brouillon, avec la même saisie et les mêmes réponses, sans déclaration ; elle sera tarifée,
     * et ses règles jugées, à nouveau.
     */
    public Quote nextRevision(String by) {
        return draft(number, revision + 1, partyId, productCode, versionNumber, plan, options, inputs, answers,
                effectiveDate, by);
    }
}
