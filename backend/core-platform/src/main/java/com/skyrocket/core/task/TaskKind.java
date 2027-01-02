package com.skyrocket.core.task;

import com.skyrocket.kernel.error.LocalizedMessage;

/**
 * Types de tâches : délai par défaut en heures calendaires (surchargé par {@code skyrocket.tasks.due-hours}) et
 * action qui ferme la tâche. La tâche libre ({@code MANUAL}) et l'anomalie de paiement, traitée hors de l'application,
 * se terminent à la main ; les autres se ferment quand l'action attendue est faite dans l'atelier ou l'administration.
 */
public enum TaskKind {
    PRODUCT_LEGAL_REVIEW(120, LocalizedMessage.of(
            "viser, demander des corrections ou rejeter la version dans l'atelier",
            "approve, request changes to or reject the version in the studio")),
    PRODUCT_CARRIER_REVIEW(120, LocalizedMessage.of(
            "viser la version ou y demander des corrections dans l'atelier",
            "approve the version or request changes in the studio")),
    PRODUCT_PUBLICATION(48, LocalizedMessage.of(
            "publier la version dans l'atelier", "publish the version in the studio")),
    PRODUCT_REWORK(120, LocalizedMessage.of(
            "corriger la version puis la soumettre à nouveau dans l'atelier",
            "fix the version then submit it again in the studio")),
    DELEGATION_APPROVAL(48, LocalizedMessage.of(
            "approuver ou rejeter la délégation dans l'administration",
            "approve or reject the delegation in the administration")),
    QUOTE_REFERRAL(24, LocalizedMessage.of(
            "accorder ou refuser le renvoi du devis dans la souscription",
            "approve or reject the quote referral in subscription")),
    QUOTE_TRANSFER(72, LocalizedMessage.of(
            "prendre en charge le dossier transmis ou le refuser dans la souscription",
            "take on or reject the transferred file in subscription")),
    QUOTE_COMPLEMENT(72, LocalizedMessage.of(
            "répondre à la demande de complément de l'agent dans la souscription",
            "answer the agent's complement request in subscription")),
    PAYMENT_ANOMALY(72, LocalizedMessage.of(
            "rembourser ou régulariser le paiement, puis terminer la tâche avec un commentaire",
            "refund or settle the payment, then complete the task with a comment")),
    PAYMENT_VALIDATION(72, LocalizedMessage.of(
            "confirmer la réception du virement ou du chèque sur le relevé bancaire, ou le rejeter, dans la souscription",
            "confirm receipt of the transfer or cheque on the bank statement, or reject it, in subscription")),
    CASH_CLOSING(24, LocalizedMessage.of(
            "vérifier la clôture de caisse et l'approuver dans la souscription",
            "check the cash desk closing and approve it in subscription")),
    DOCUMENT_REVIEW(72, LocalizedMessage.of(
            "valider ou refuser la pièce du dossier dans la console de revue des pièces",
            "validate or reject the dossier document in the document review console")),
    REFUND_PAYMENT(72, LocalizedMessage.of(
            "rembourser l'assuré puis enregistrer le remboursement de la quittance dans la souscription",
            "refund the policyholder then record the refund of the invoice in subscription")),
    PREMIUM_FOLLOW_UP(48, LocalizedMessage.of(
            "appeler l'assuré au sujet de l'échéance impayée puis l'encaisser depuis la page du contrat",
            "call the policyholder about the unpaid instalment then collect it from the policy page")),
    DOCUMENT_AUDIT(168, LocalizedMessage.of(
            "confirmer ou infirmer la validation automatique de la pièce dans la console de revue des pièces",
            "confirm or overturn the automatic validation of the document in the document review console")),
    INFORMATION_NOTICE(72, LocalizedMessage.of(
            "prendre connaissance de l'information puis la marquer comme lue",
            "read the information then mark it as read")),
    CLAIM_COVERAGE_REVIEW(48, LocalizedMessage.of(
            "ouvrir le dossier ou refuser la prise en charge depuis la fiche du sinistre",
            "open the claim or reject cover from the claim page")),
    MANUAL(72, null);

    private final int defaultDueHours;
    private final LocalizedMessage closingAction;

    TaskKind(int defaultDueHours, LocalizedMessage closingAction) {
        this.defaultDueHours = defaultDueHours;
        this.closingAction = closingAction;
    }

    /**
     * Vrai pour les tâches qui se terminent à la main : la tâche libre, l'anomalie de paiement et l'information (une
     * validation faite au nom d'un autre, un code de validation défini ou remis à zéro).
     */
    public boolean manual() {
        return this == MANUAL || this == PAYMENT_ANOMALY || this == INFORMATION_NOTICE;
    }

    int defaultDueHours() {
        return defaultDueHours;
    }

    /** Action qui ferme la tâche ; {@code null} pour la tâche libre. */
    LocalizedMessage closingAction() {
        return closingAction;
    }
}
