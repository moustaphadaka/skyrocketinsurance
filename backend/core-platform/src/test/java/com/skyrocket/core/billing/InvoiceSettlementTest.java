package com.skyrocket.core.billing;

import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.billing.InvoiceSettlement.Settlement;
import com.skyrocket.kernel.money.RoundingRule;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Règles de quittancement (§5.8) : échéances annulées et remboursement d'une résiliation ou d'une annulation. */
class InvoiceSettlementTest {

    private static final LocalDate START = LocalDate.of(2027, 1, 1);
    private static final UUID POLICY = UUID.fromString("0194b2c3-0000-7000-8000-0000000000aa");

    @Test
    void la_resiliation_annule_les_echeances_a_venir_et_deduit_leur_prime() {
        List<Invoice> invoices = quarterly(InvoiceStatus.PAID, InvoiceStatus.PAID, InvoiceStatus.ISSUED,
                InvoiceStatus.ISSUED);

        Settlement settlement = InvoiceSettlement.onCancellation(invoices, START.plusMonths(6),
                new BigDecimal("49863"), RoundingRule.GNF_INVOICE_TOTAL);

        assertThat(settlement.toCancel()).extracting(Invoice::instalment).containsExactly(3, 4);
        assertThat(settlement.refund()).isNull();
    }

    @Test
    void le_remboursement_est_la_ristourne_moins_les_echeances_annulees() {
        List<Invoice> invoices = quarterly(InvoiceStatus.PAID, InvoiceStatus.PAID, InvoiceStatus.ISSUED,
                InvoiceStatus.ISSUED);

        Settlement settlement = InvoiceSettlement.onCancellation(invoices, START.plusMonths(5),
                new BigDecimal("58150"), RoundingRule.GNF_INVOICE_TOTAL);

        assertThat(settlement.toCancel()).extracting(Invoice::instalment).containsExactly(3, 4);
        assertThat(settlement.refund().netPremium()).isEqualByComparingTo("8150");
        assertThat(settlement.refund().policyFee()).isEqualByComparingTo("0");
        assertThat(settlement.refund().taxes()).isEqualByComparingTo("0");
        assertThat(settlement.refund().rounding()).isEqualByComparingTo("50");
        assertThat(settlement.refund().total()).isEqualByComparingTo("8200");
    }

    @Test
    void l_echeance_echue_impayee_reste_due() {
        List<Invoice> invoices = quarterly(InvoiceStatus.PAID, InvoiceStatus.ISSUED, InvoiceStatus.ISSUED,
                InvoiceStatus.ISSUED);

        Settlement settlement = InvoiceSettlement.onCancellation(invoices, START.plusMonths(4),
                new BigDecimal("66575"), RoundingRule.GNF_INVOICE_TOTAL);

        assertThat(settlement.toCancel()).extracting(Invoice::instalment).containsExactly(3, 4);
        assertThat(settlement.refund().netPremium()).isEqualByComparingTo("16575");
    }

    @Test
    void le_remboursement_est_arrondi_a_la_centaine() {
        List<Invoice> single = List.of(premium(1, 1, InvoiceStatus.PAID, START, "100000", "5000", "6000", "0",
                "111000"));

        Settlement rounded = InvoiceSettlement.onCancellation(single, START.plusMonths(10), new BigDecimal("12345"),
                RoundingRule.GNF_INVOICE_TOTAL);
        Settlement exact = InvoiceSettlement.onCancellation(single, START.plusMonths(10), new BigDecimal("12345"),
                null);
        Settlement nothing = InvoiceSettlement.onCancellation(single, START.plusMonths(10), new BigDecimal("30"),
                RoundingRule.GNF_INVOICE_TOTAL);

        assertThat(rounded.toCancel()).isEmpty();
        assertThat(rounded.refund().netPremium()).isEqualByComparingTo("12345");
        assertThat(rounded.refund().taxes()).isEqualByComparingTo("0");
        assertThat(rounded.refund().policyFee()).isEqualByComparingTo("0");
        assertThat(rounded.refund().rounding()).isEqualByComparingTo("-45");
        assertThat(rounded.refund().total()).isEqualByComparingTo("12300");
        assertThat(rounded.refund().total().scale()).isEqualTo(new BigDecimal("12345").scale());
        assertThat(exact.refund().rounding()).isEqualByComparingTo("0");
        assertThat(exact.refund().total()).isEqualByComparingTo("12345");
        assertThat(nothing.refund()).isNull();
    }

    @Test
    void l_annulation_rembourse_le_paye_ttc() {
        List<Invoice> invoices = quarterly(InvoiceStatus.PAID, InvoiceStatus.ISSUED, InvoiceStatus.ISSUED,
                InvoiceStatus.ISSUED);

        Settlement refunded = InvoiceSettlement.onAnnulment(invoices, true);
        Settlement kept = InvoiceSettlement.onAnnulment(invoices, false);

        assertThat(refunded.toCancel()).extracting(Invoice::instalment).containsExactly(2, 3, 4);
        assertThat(refunded.refund().netPremium()).isEqualByComparingTo("25000");
        assertThat(refunded.refund().policyFee()).isEqualByComparingTo("5000");
        assertThat(refunded.refund().taxes()).isEqualByComparingTo("1500");
        assertThat(refunded.refund().rounding()).isEqualByComparingTo("0");
        assertThat(refunded.refund().total()).isEqualByComparingTo("31500");
        assertThat(kept.toCancel()).extracting(Invoice::instalment).containsExactly(2, 3, 4);
        assertThat(kept.refund()).isNull();
    }

    @Test
    void l_annulation_additionne_toutes_les_echeances_payees() {
        List<Invoice> invoices = quarterly(InvoiceStatus.PAID, InvoiceStatus.PAID, InvoiceStatus.ISSUED,
                InvoiceStatus.ISSUED);

        Settlement settlement = InvoiceSettlement.onAnnulment(invoices, true);

        assertThat(settlement.refund().netPremium()).isEqualByComparingTo("50000");
        assertThat(settlement.refund().taxes()).isEqualByComparingTo("3000");
        assertThat(settlement.refund().total()).isEqualByComparingTo("58000");
    }

    @Test
    void l_annulation_deduit_les_ristournes_deja_accordees() {
        List<Invoice> invoices = List.of(
                premium(1, 1, InvoiceStatus.PAID, START, "300000", "5000", "30000", "0", "335000"),
                ristourne(InvoiceStatus.ISSUED, "20000", "2000", "0", "22000"),
                ristourne(InvoiceStatus.REFUNDED, "10000", "1000", "0", "11000"));

        Settlement settlement = InvoiceSettlement.onAnnulment(invoices, true);

        assertThat(settlement.refund().netPremium()).isEqualByComparingTo("270000");
        assertThat(settlement.refund().policyFee()).isEqualByComparingTo("5000");
        assertThat(settlement.refund().taxes()).isEqualByComparingTo("27000");
        assertThat(settlement.refund().rounding()).isEqualByComparingTo("0");
        assertThat(settlement.refund().total()).isEqualByComparingTo("302000");
    }

    @Test
    void une_ristourne_qui_couvre_le_paye_ne_laisse_rien_a_rembourser() {
        List<Invoice> invoices = List.of(
                premium(1, 4, InvoiceStatus.PAID, START, "25000", "5000", "1500", "0", "31500"),
                premium(2, 4, InvoiceStatus.ISSUED, START.plusMonths(3), "25000", "0", "1500", "0", "26500"),
                ristourne(InvoiceStatus.ISSUED, "30000", "1800", "-300", "31500"));

        Settlement settlement = InvoiceSettlement.onAnnulment(invoices, true);

        assertThat(settlement.toCancel()).extracting(Invoice::instalment).containsExactly(2);
        assertThat(settlement.refund()).isNull();
    }

    @Test
    void une_quittance_annulee_ou_payee_n_est_jamais_annulee_de_nouveau() {
        List<Invoice> invoices = List.of(
                premium(1, 4, InvoiceStatus.PAID, START, "25000", "5000", "1500", "0", "31500"),
                premium(2, 4, InvoiceStatus.CANCELLED, START.plusMonths(3), "25000", "0", "1500", "0", "26500"),
                premium(3, 4, InvoiceStatus.ISSUED, START.plusMonths(6), "25000", "0", "1500", "0", "26500"),
                refund(InvoiceStatus.ISSUED, "1000"));

        assertThat(InvoiceSettlement.onCancellation(invoices, START.plusMonths(1), new BigDecimal("1"), null)
                .toCancel()).extracting(Invoice::instalment).containsExactly(3);
        assertThat(InvoiceSettlement.onAnnulment(invoices, false).toCancel())
                .extracting(Invoice::instalment).containsExactly(3);
    }

    @Test
    void une_prime_emise_dont_la_date_est_passee_est_en_retard() {
        LocalDate today = START.plusMonths(3);
        Invoice due = premium(2, 4, InvoiceStatus.ISSUED, today.minusDays(1), "25000", "0", "1500", "0", "26500");
        Invoice dueToday = premium(2, 4, InvoiceStatus.ISSUED, today, "25000", "0", "1500", "0", "26500");
        Invoice paid = premium(2, 4, InvoiceStatus.PAID, today.minusDays(1), "25000", "0", "1500", "0", "26500");
        Invoice refund = refund(InvoiceStatus.ISSUED, "1000");

        assertThat(due.overdue(today)).isTrue();
        assertThat(dueToday.overdue(today)).isFalse();
        assertThat(paid.overdue(today)).isFalse();
        assertThat(refund.overdue(today.plusYears(1))).isFalse();
    }

    /** Quatre échéances trimestrielles de 25 000 net et 1 500 de taxes ; la première porte 5 000 d'accessoires. */
    private static List<Invoice> quarterly(InvoiceStatus... statuses) {
        return List.of(
                premium(1, 4, statuses[0], START, "25000", "5000", "1500", "0", "31500"),
                premium(2, 4, statuses[1], START.plusMonths(3), "25000", "0", "1500", "0", "26500"),
                premium(3, 4, statuses[2], START.plusMonths(6), "25000", "0", "1500", "0", "26500"),
                premium(4, 4, statuses[3], START.plusMonths(9), "25000", "0", "1500", "0", "26500"));
    }

    private static Invoice premium(int instalment, int instalments, InvoiceStatus status, LocalDate dueDate,
            String net, String fee, String taxes, String rounding, String total) {
        boolean paid = status == InvoiceStatus.PAID;
        return new Invoice(UUID.randomUUID(), "QUI-2027-00000" + instalment, InvoiceKind.PREMIUM, "POLICY", POLICY,
                "POL-2027-000001", UUID.randomUUID(), instalment, instalments, null, 1, dueDate, "GNF", new BigDecimal(net),
                new BigDecimal(fee), new BigDecimal(taxes), List.of(), new BigDecimal(rounding), new BigDecimal(total),
                status, paid ? UUID.randomUUID() : null, paid ? "PAI-0000000001" : null, paid ? "CASH" : null,
                paid ? "REC-1" : null, paid ? Instant.parse("2027-01-01T08:00:00Z") : null, null, null, null, null,
                null, null, null, null, null, Instant.parse("2027-01-01T08:00:00Z"), "agent", 0);
    }

    /** Ristourne d'avenant, composante par composante. */
    private static Invoice ristourne(InvoiceStatus status, String net, String taxes, String rounding, String total) {
        return new Invoice(UUID.randomUUID(), "QUI-2027-000098", InvoiceKind.REFUND, "POLICY", POLICY,
                "POL-2027-000001", UUID.randomUUID(), null, null, 2, null, START, "GNF", new BigDecimal(net), BigDecimal.ZERO,
                new BigDecimal(taxes), List.of(), new BigDecimal(rounding), new BigDecimal(total), status, null, null,
                null, null, null, null, null, null, RefundReason.ENDORSEMENT, null, null, null, null, null,
                Instant.parse("2027-01-01T08:00:00Z"), "agent", 0);
    }

    private static Invoice refund(InvoiceStatus status, String total) {
        return new Invoice(UUID.randomUUID(), "QUI-2027-000099", InvoiceKind.REFUND, "POLICY", POLICY,
                "POL-2027-000001", UUID.randomUUID(), null, null, null, null, START, "GNF", new BigDecimal(total), BigDecimal.ZERO,
                BigDecimal.ZERO, List.of(), BigDecimal.ZERO, new BigDecimal(total), status, null, null, null, null,
                null, null, null, null, RefundReason.CANCELLATION, null, null, null, null, null,
                Instant.parse("2027-01-01T08:00:00Z"), "agent", 0);
    }
}
