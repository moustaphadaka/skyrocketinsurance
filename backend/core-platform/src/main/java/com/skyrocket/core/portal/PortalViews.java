package com.skyrocket.core.portal;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.common.web.Link;
import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.InvoiceKind;
import com.skyrocket.core.policy.InvoiceFollowUp;
import com.skyrocket.core.billing.PaymentRequest;
import com.skyrocket.core.document.StoredDocument;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Vues de l'espace client : le strict nécessaire au client, sans rien du back-office (rôles, auteurs, liens internes). */
final class PortalViews {

    static final String POLICIES = "/api/v1/portal/policies";

    private PortalViews() {}

    static String policy(UUID id) {
        return POLICIES + "/" + id;
    }

    static String document(UUID policyId, UUID documentId) {
        return policy(policyId) + "/documents/" + documentId;
    }

    /** Montant en texte décimal sans zéros superflus (« 157000 », « 0.5 »), comme dans le back-office. */
    static String amount(java.math.BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    /** Attestation d'un contrat dans la liste : numéro et état à cet instant. */
    record AttestationRef(String number, String status) {}

    /** Contrat dans la liste du client. */
    record PortalPolicy(
            UUID id,
            String number,
            String product,
            String status,
            String holder,
            @JsonInclude(JsonInclude.Include.NON_NULL) String plate,
            Instant startsAt,
            LocalDate endsOn,
            String totalPremium,
            String currency,
            @JsonInclude(JsonInclude.Include.NON_NULL) AttestationRef attestation,
            Map<String, Link> _links) {}

    /** Attestation du contrat : numéro, état et adresse publique de vérification (celle du QR code). */
    record AttestationView(String number, String status, String verificationUrl) {}

    /** Document du contrat, avec son lien de téléchargement dans l'espace client. */
    record DocumentView(UUID id, String kind, String title, String mediaType, int size, String href) {

        static DocumentView of(UUID policyId, StoredDocument document, String language) {
            return new DocumentView(document.id(), document.kind(), title(document, language), document.mediaType(),
                    document.size(), document(policyId, document.id()));
        }

        private static String title(StoredDocument document, String language) {
            boolean en = "en".equals(language);
            return switch (document.kind()) {
                case "POLICY_SCHEDULE" -> en ? "Policy schedule" : "Conditions particulières";
                case "INVOICE" -> en ? "Premium receipt" : "Quittance";
                case "ATTESTATION" -> en ? "Insurance certificate" : "Attestation d'assurance";
                case "ENDORSEMENT" -> en ? "Endorsement" : "Avenant";
                case "INSTALMENT_RECEIPT" -> en ? "Instalment receipt" : "Quittance d'échéance";
                case "REFUND_RECEIPT" -> en ? "Refund receipt" : "Quittance de remboursement";
                case "FORMAL_NOTICE" -> en ? "Formal notice" : "Mise en demeure";
                case "POLICY_SCHEDULE_DUPLICATE" -> en ? "Policy schedule (duplicate)"
                        : "Conditions particulières (duplicata)";
                case "ATTESTATION_DUPLICATE" -> en ? "Insurance certificate (duplicate)"
                        : "Attestation d'assurance (duplicata)";
                default -> document.fileName();
            };
        }
    }

    /**
     * Quittance : numéro, nature (prime ou remboursement), échéance n/N et sa date (une prime), numéro d'avenant (une
     * prime complémentaire ou une ristourne d'avenant), état, retard, total et date de paiement ; pour une échéance
     * sous procédure de non-paiement, la date de la mise en demeure et celle de la suspension (prévue, puis faite).
     */
    record InvoiceView(String number, String kind,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer instalment,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer instalments,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer term,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer endorsement,
            @JsonInclude(JsonInclude.Include.NON_NULL) LocalDate dueDate,
            String status, boolean overdue, String total, String currency,
            @JsonInclude(JsonInclude.Include.NON_NULL) Instant paidAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) LocalDate formalNoticeOn,
            @JsonInclude(JsonInclude.Include.NON_NULL) LocalDate suspensionOn) {

        /** Quittance, avec la mise en demeure et la suspension d'une procédure de non-paiement ouverte. */
        static InvoiceView of(Invoice invoice, LocalDate today, InvoiceFollowUp followUp) {
            boolean premium = invoice.kind() == InvoiceKind.PREMIUM;
            boolean open = followUp != null && followUp.dunning() != null && followUp.dunning().open();
            return new InvoiceView(invoice.number(), invoice.kind().name(), invoice.instalment(),
                    invoice.instalments(), invoice.term(), invoice.endorsement(), premium ? invoice.dueDate() : null, invoice.status().name(),
                    invoice.overdue(today), amount(invoice.total()), invoice.currency(), invoice.paidAt(),
                    open ? followUp.dunning().noticeOn() : null, open ? followUp.customerSuspensionOn() : null);
        }
    }

    /** Paiement confirmé : référence, moyen, montant et date de confirmation. */
    record PaymentView(String reference, String method, String amount, String currency, Instant confirmedAt) {

        static PaymentView of(PaymentRequest payment) {
            return new PaymentView(payment.reference(), payment.method(), PortalViews.amount(payment.amount()),
                    payment.currency(), payment.confirmedAt());
        }
    }

    /** Contrat complet du client : attestation, documents, quittances et paiements. */
    record PortalPolicyDetail(
            UUID id,
            String number,
            String product,
            String plan,
            String status,
            String holder,
            @JsonInclude(JsonInclude.Include.NON_NULL) String plate,
            Instant startsAt,
            int term,
            LocalDate termStartsOn,
            LocalDate endsOn,
            String totalPremium,
            String currency,
            @JsonInclude(JsonInclude.Include.NON_NULL) AttestationView attestation,
            List<DocumentView> documents,
            List<InvoiceView> invoices,
            List<PaymentView> payments) {}
}
