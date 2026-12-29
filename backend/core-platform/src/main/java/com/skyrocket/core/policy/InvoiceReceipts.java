package com.skyrocket.core.policy;

import static com.skyrocket.core.policy.PolicyService.OBJECT_TYPE;

import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.InvoicePaid;
import com.skyrocket.core.billing.InvoiceRefunded;
import com.skyrocket.core.billing.Invoices;
import com.skyrocket.core.document.DocumentContent;
import com.skyrocket.core.document.Documents;
import com.skyrocket.core.document.StoredDocument;
import com.skyrocket.core.org.Branding;
import com.skyrocket.core.party.Party;
import com.skyrocket.core.party.PartyService;
import java.time.Instant;
import java.util.Optional;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Quittances PDF des échéances payées après l'émission et des remboursements effectués (§5.8) : rendues dans la langue
 * préférée du client, à la marque du locataire, rangées parmi les documents du contrat et rattachées à la quittance,
 * dans la transaction du lettrage ou de l'enregistrement du remboursement.
 */
@Component
class InvoiceReceipts {

    private static final String SYSTEM = "system:billing";

    private final PolicyRepository policies;
    private final Invoices invoices;
    private final Documents documents;
    private final PartyService parties;
    private final Branding branding;

    InvoiceReceipts(PolicyRepository policies, Invoices invoices, Documents documents, PartyService parties,
            Branding branding) {
        this.policies = policies;
        this.invoices = invoices;
        this.documents = documents;
        this.parties = parties;
        this.branding = branding;
    }

    @EventListener
    void on(InvoicePaid paid) {
        policies.find(paid.subjectId()).ifPresent(policy -> {
            Invoice invoice = invoices.find(paid.invoiceId());
            String language = language(policy);
            render(invoice, policy, PolicyDocuments.INSTALMENT_RECEIPT,
                    PolicyDocuments.invoiceFileName(invoice, language),
                    PolicyDocuments.instalmentReceipt(branding.current().displayName(), language, invoice, policy),
                    Optional.ofNullable(invoice.paidAt()).orElseGet(Instant::now), SYSTEM);
        });
    }

    @EventListener
    void on(InvoiceRefunded refunded) {
        policies.find(refunded.subjectId()).ifPresent(policy -> {
            Invoice invoice = invoices.find(refunded.invoiceId());
            String language = language(policy);
            render(invoice, policy, PolicyDocuments.REFUND_RECEIPT, PolicyDocuments.refundFileName(invoice, language),
                    PolicyDocuments.refundReceipt(branding.current().displayName(), language, invoice, policy),
                    Optional.ofNullable(invoice.refundedAt()).orElseGet(Instant::now),
                    Optional.ofNullable(invoice.refundedBy()).orElse(SYSTEM));
        });
    }

    private void render(Invoice invoice, Policy policy, String kind, String fileName, DocumentContent content,
            Instant at, String by) {
        StoredDocument stored = documents.generate(OBJECT_TYPE, policy.id(), kind, fileName, content, at, by);
        invoices.attachDocument(invoice.id(), stored.id());
    }

    private String language(Policy policy) {
        return parties.recipient(policy.partyId()).map(Party::preferredLanguage).orElse("fr");
    }
}
