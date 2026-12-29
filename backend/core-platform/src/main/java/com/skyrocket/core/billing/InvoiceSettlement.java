package com.skyrocket.core.billing;

import com.skyrocket.kernel.money.RoundingRule;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Function;

/**
 * Règlement des quittances d'un contrat qui s'arrête (§5.6, §5.8), sans effet : quelles primes émises annuler, et quel
 * remboursement émettre. Résiliation : les échéances émises dues au jour de la résiliation ou après sont annulées ;
 * l'assuré est remboursé de la ristourne diminuée de leur prime nette, total arrondi selon le pack. Annulation : toutes
 * les échéances émises sont annulées ; l'erreur d'émission rembourse ce qui a été payé, diminué des remboursements déjà
 * accordés (ristournes d'avenant ou de résiliation), composante par composante.
 */
public final class InvoiceSettlement {

    private InvoiceSettlement() {}

    /** Montants d'une quittance de remboursement. */
    public record Lines(BigDecimal netPremium, BigDecimal policyFee, BigDecimal taxes, BigDecimal rounding,
            BigDecimal total) {}

    /** Primes à annuler et remboursement à émettre ({@code null} : rien à rembourser). */
    public record Settlement(List<Invoice> toCancel, Lines refund) {

        public Settlement {
            toCancel = List.copyOf(toCancel);
        }
    }

    /**
     * Résiliation à compter de {@code from} avec la ristourne {@code ristourne} (prime nette non courue du terme) :
     * remboursement net max(0, ristourne − prime nette des échéances annulées), total arrondi par {@code rounding}
     * ({@code null} : sans arrondi), aucun remboursement si ce total n'est pas positif.
     */
    public static Settlement onCancellation(List<Invoice> invoices, LocalDate from, BigDecimal ristourne,
            RoundingRule rounding) {
        List<Invoice> toCancel = issuedPremiums(invoices).stream()
                .filter(invoice -> !invoice.dueDate().isBefore(from))
                .toList();
        BigDecimal net = ristourne.subtract(sum(toCancel, Invoice::netPremium));
        if (net.signum() <= 0) {
            return new Settlement(toCancel, null);
        }
        BigDecimal total = rounding == null ? net : rounding.apply(net).setScale(net.scale());
        if (total.signum() <= 0) {
            return new Settlement(toCancel, null);
        }
        BigDecimal zero = BigDecimal.ZERO.setScale(net.scale());
        return new Settlement(toCancel, new Lines(net, zero, zero, total.subtract(net), total));
    }

    /**
     * Annulation : toutes les échéances émises sont annulées ; avec {@code refundPaid} (erreur d'émission), les primes
     * payées sont remboursées, diminuées des remboursements déjà accordés (émis ou effectués : une ristourne d'avenant ou
     * de résiliation ne se rembourse pas deux fois), composante par composante ; rien si ce total n'est pas positif.
     */
    public static Settlement onAnnulment(List<Invoice> invoices, boolean refundPaid) {
        List<Invoice> toCancel = issuedPremiums(invoices);
        List<Invoice> paid = invoices.stream()
                .filter(invoice -> invoice.kind() == InvoiceKind.PREMIUM && invoice.status() == InvoiceStatus.PAID)
                .toList();
        if (!refundPaid || paid.isEmpty()) {
            return new Settlement(toCancel, null);
        }
        List<Invoice> granted = invoices.stream().filter(invoice -> invoice.kind() == InvoiceKind.REFUND).toList();
        Lines refund = new Lines(net(paid, granted, Invoice::netPremium), net(paid, granted, Invoice::policyFee),
                net(paid, granted, Invoice::taxes), net(paid, granted, Invoice::rounding),
                net(paid, granted, Invoice::total));
        return new Settlement(toCancel, refund.total().signum() > 0 ? refund : null);
    }

    private static BigDecimal net(List<Invoice> paid, List<Invoice> granted, Function<Invoice, BigDecimal> amount) {
        return sum(paid, amount).subtract(sum(granted, amount));
    }

    private static List<Invoice> issuedPremiums(List<Invoice> invoices) {
        return invoices.stream()
                .filter(invoice -> invoice.kind() == InvoiceKind.PREMIUM && invoice.status() == InvoiceStatus.ISSUED)
                .toList();
    }

    private static BigDecimal sum(List<Invoice> invoices, Function<Invoice, BigDecimal> amount) {
        return invoices.stream().map(amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
