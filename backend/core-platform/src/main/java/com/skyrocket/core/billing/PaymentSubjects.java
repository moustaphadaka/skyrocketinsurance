package com.skyrocket.core.billing;

import com.skyrocket.kernel.error.LocalizedMessage;
import org.springframework.stereotype.Component;

/**
 * Désignation et lien d'écran du sujet d'une demande de paiement déjà enregistrée : le devis, ou le contrat de la
 * quittance réglée.
 */
@Component
class PaymentSubjects {

    private static final String POLICY = "POLICY";

    private final InvoiceRepository invoices;

    PaymentSubjects(InvoiceRepository invoices) {
        this.invoices = invoices;
    }

    /** Lien de la page de souscription du sujet : le devis, ou le contrat de la quittance. */
    String link(PaymentRequest request) {
        if (PaymentService.SUBJECT_INVOICE.equals(request.subjectType())) {
            return invoices.find(request.subjectId()).map(PaymentSubjects::policyLink)
                    .orElse("/souscription/contrats");
        }
        return "/souscription/devis/" + request.subjectId();
    }

    /**
     * Ressource d'API du sujet : le devis, ou la quittance sous son contrat ({@code null} si la quittance n'est pas
     * celle d'un contrat).
     */
    String resource(PaymentRequest request) {
        if (PaymentService.SUBJECT_INVOICE.equals(request.subjectType())) {
            return invoices.find(request.subjectId())
                    .filter(invoice -> POLICY.equals(invoice.subjectType()))
                    .map(invoice -> "/api/v1/policies/" + invoice.subjectId() + "/invoices/" + invoice.id())
                    .orElse(null);
        }
        return "/api/v1/quotes/" + request.subjectId();
    }

    /** Désignation du sujet dans une liste : « devis … », « quittance … ». */
    static LocalizedMessage label(PaymentRequest request) {
        return PaymentService.SUBJECT_INVOICE.equals(request.subjectType())
                ? LocalizedMessage.of("quittance " + request.subjectLabel(), "receipt " + request.subjectLabel())
                : LocalizedMessage.of("devis " + request.subjectLabel(), "quote " + request.subjectLabel());
    }

    /** Désignation du sujet en début de phrase : « Le devis … », « La quittance … ». */
    static LocalizedMessage subject(PaymentRequest request) {
        return PaymentService.SUBJECT_INVOICE.equals(request.subjectType())
                ? LocalizedMessage.of("La quittance " + request.subjectLabel(), "Receipt " + request.subjectLabel())
                : LocalizedMessage.of("Le devis " + request.subjectLabel(), "Quote " + request.subjectLabel());
    }

    /** Page du contrat d'une quittance de contrat ; liste des contrats sinon. */
    static String policyLink(Invoice invoice) {
        return POLICY.equals(invoice.subjectType())
                ? "/souscription/contrats/" + invoice.subjectId()
                : "/souscription/contrats";
    }
}
