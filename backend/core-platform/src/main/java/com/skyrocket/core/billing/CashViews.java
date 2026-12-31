package com.skyrocket.core.billing;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.common.web.Link;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Représentations des sessions de caisse (contrat {@code billing.yaml}). */
final class CashViews {

    static final String SESSIONS = "/api/v1/cash-sessions";
    private static final Map<String, String> ACTION_PATHS = Map.of("close", "/closure", "approve", "/approval",
            "approveOnBehalf", "/approval");

    private CashViews() {}

    static String session(UUID id) {
        return SESSIONS + "/" + id;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CashSessionView(
            UUID id,
            String cashier,
            CashSessionStatus status,
            String currency,
            BigDecimal openingFloat,
            Instant openedAt,
            BigDecimal cashTotal,
            int receiptCount,
            BigDecimal expectedAmount,
            Instant closedAt,
            BigDecimal countedAmount,
            BigDecimal discrepancy,
            String justification,
            String depositReference,
            Instant approvedAt,
            String approvedBy,
            String approvalComment,
            String onBehalfReason,
            long version,
            List<CashReceiptView> receipts,
            Map<String, Link> _links) {

        static CashSessionView of(CashSession session, List<String> actions, List<CashReceipt> receipts) {
            Map<String, Link> links = new LinkedHashMap<>();
            links.put("self", new Link(session(session.id())));
            for (String action : actions) {
                links.put(action, new Link(session(session.id()) + ACTION_PATHS.get(action)));
            }
            BigDecimal expected = session.expectedAmount() == null ? session.expectedNow() : session.expectedAmount();
            return new CashSessionView(session.id(), session.cashier(), session.status(), session.currency(),
                    session.openingFloat(), session.openedAt(), session.cashTotal(), session.receiptCount(), expected,
                    session.closedAt(), session.countedAmount(), session.discrepancy(), session.justification(),
                    session.depositReference(), session.approvedAt(), session.approvedBy(), session.approvalComment(),
                    session.onBehalfReason(), session.version(), receipts == null ? null : receipts.stream().map(CashReceiptView::of).toList(),
                    links);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CashReceiptView(
            UUID paymentId,
            String reference,
            String receiptNumber,
            String subjectType,
            PaymentViews.QuoteRef quote,
            PaymentViews.InvoiceRef invoice,
            BigDecimal amount,
            String currency,
            String payerName,
            Instant confirmedAt,
            Map<String, Link> _links) {

        static CashReceiptView of(CashReceipt receipt) {
            boolean invoice = PaymentService.SUBJECT_INVOICE.equals(receipt.subjectType());
            return new CashReceiptView(receipt.paymentId(), receipt.reference(), receipt.receiptNumber(),
                    invoice ? PaymentViews.INVOICE : PaymentViews.QUOTE,
                    invoice ? null : new PaymentViews.QuoteRef(receipt.quoteId(), receipt.quoteReference()),
                    invoice ? new PaymentViews.InvoiceRef(receipt.quoteId(), receipt.quoteReference()) : null,
                    receipt.amount(),
                    receipt.currency(), receipt.payerName(), receipt.confirmedAt(),
                    Map.of("payment", new Link(PaymentViews.payment(receipt.paymentId()))));
        }
    }
}
