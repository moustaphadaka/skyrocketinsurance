package com.skyrocket.core.billing;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.common.web.Link;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Représentations des demandes de paiement (contrat {@code billing.yaml}). */
final class PaymentViews {

    static final String PAYMENTS = "/api/v1/payment-requests";
    static final String QUOTE = "QUOTE";
    static final String INVOICE = "INVOICE";
    private static final Map<String, String> ACTION_PATHS = Map.of("cancel", "/cancellation", "check", "/status-check",
            "confirm", "/confirmation", "reject", "/rejection", "confirmOnBehalf", "/confirmation",
            "rejectOnBehalf", "/rejection");

    private PaymentViews() {}

    static String payment(UUID id) {
        return PAYMENTS + "/" + id;
    }

    record QuoteRef(UUID id, String reference) {}

    /** Quittance réglée : son identifiant et son numéro. */
    record InvoiceRef(UUID id, String number) {}

    record MerchantView(String holderKind, String holderName, String accountCode) {
        static MerchantView of(MerchantAccount merchant) {
            return new MerchantView(merchant.holderKind(), merchant.holderName(), merchant.accountCode());
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PaymentView(
            UUID id,
            String reference,
            String subjectType,
            QuoteRef quote,
            InvoiceRef invoice,
            String method,
            String provider,
            BigDecimal amount,
            String currency,
            int instalment,
            int instalments,
            String payerPhone,
            MerchantView merchant,
            String payerName,
            String externalReference,
            String bankName,
            String receiptNumber,
            UUID cashSessionId,
            String confirmedBy,
            String onBehalfReason,
            PaymentStatus status,
            Instant createdAt,
            String createdBy,
            Instant expiresAt,
            Instant notifiedAt,
            Instant confirmedAt,
            String transactionId,
            Instant failedAt,
            String failureReason,
            Instant cancelledAt,
            String cancelledBy,
            Instant expiredAt,
            String anomaly,
            Instant lastCheckedAt,
            long version,
            Map<String, Link> _links) {

        /**
         * Demande et liens permis ; {@code subjectHref} est la ressource du sujet : le devis (lien {@code quote}) ou
         * la quittance du contrat (lien {@code invoice}, absent si elle n'est plus lisible).
         */
        static PaymentView of(PaymentRequest request, PaymentStatus status, List<String> actions,
                String subjectHref) {
            boolean invoice = PaymentService.SUBJECT_INVOICE.equals(request.subjectType());
            Map<String, Link> links = new LinkedHashMap<>();
            links.put("self", new Link(payment(request.id())));
            if (subjectHref != null) {
                links.put(invoice ? "invoice" : "quote", new Link(subjectHref));
            }
            for (String action : actions) {
                links.put(action, new Link(payment(request.id()) + ACTION_PATHS.get(action)));
            }
            return new PaymentView(request.id(), request.reference(), invoice ? INVOICE : QUOTE,
                    invoice ? null : new QuoteRef(request.subjectId(), request.subjectLabel()),
                    invoice ? new InvoiceRef(request.subjectId(), request.subjectLabel()) : null,
                    request.method(), request.provider(),
                    request.amount(), request.currency(), request.instalment(), request.instalments(),
                    request.payerPhone(), MerchantView.of(request.merchant()), request.details().payerName(),
                    request.details().externalReference(), request.details().bankName(),
                    request.details().receiptNumber(), request.details().cashSessionId(),
                    request.details().confirmedBy(), request.details().onBehalfReason(), status, request.createdAt(),
                    request.createdBy(), request.expiresAt(), request.notifiedAt(), request.confirmedAt(),
                    request.transactionId(), request.failedAt(), request.failureReason(), request.cancelledAt(),
                    request.cancelledBy(), request.expiredAt(), request.anomaly(), request.lastCheckedAt(),
                    request.version(), links);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ProposalView(
            BigDecimal amount,
            String currency,
            int instalment,
            int instalments,
            String payerPhone,
            List<MethodOfferView> methods) {

        static ProposalView of(PaymentService.Proposal proposal) {
            return new ProposalView(proposal.amount(), proposal.currency(), proposal.instalment(),
                    proposal.instalments(), proposal.payerPhone(), proposal.methods().stream()
                            .map(offer -> new MethodOfferView(offer.method(), MerchantView.of(offer.merchant())))
                            .toList());
        }
    }

    record MethodOfferView(String method, MerchantView merchant) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PaymentListView(List<PaymentView> items, ProposalView proposal, Map<String, Link> _links) {}
}
