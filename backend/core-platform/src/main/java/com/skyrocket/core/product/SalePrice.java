package com.skyrocket.core.product;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Prix de vente d'une formule à une date d'effet : prime par garantie, prime nette, pack appliqué, quittance (coût
 * de police, taxes, arrondi, TTC), durée, échéancier et règles de souscription déclenchées. Les montants sont à la
 * précision de la devise.
 */
public record SalePrice(
        String currency,
        String plan,
        List<SaleCoverage> coverages,
        BigDecimal netPremium,
        PackRef pack,
        SaleInvoice invoice,
        int termMonths,
        List<SaleInstalment> schedule,
        List<SaleRule> rules) {

    public SalePrice {
        coverages = List.copyOf(coverages);
        schedule = List.copyOf(schedule);
        rules = rules == null ? List.of() : List.copyOf(rules);
    }

    /** Prix sans règle de souscription déclenchée. */
    public SalePrice(
            String currency,
            String plan,
            List<SaleCoverage> coverages,
            BigDecimal netPremium,
            PackRef pack,
            SaleInvoice invoice,
            int termMonths,
            List<SaleInstalment> schedule) {
        this(currency, plan, coverages, netPremium, pack, invoice, termMonths, schedule, List.of());
    }

    /**
     * Règle de souscription déclenchée (§4.2) : code stable, effet ({@code EXCLUSION}, {@code REFERRAL},
     * {@code WARNING}), message et niveau de délégation requis pour un renvoi.
     */
    public record SaleRule(String code, String effect, LocalizedText message, Integer level) {}

    public record SaleCoverage(String code, BigDecimal premium) {}

    /** Pack juridictionnel appliqué. */
    public record PackRef(String jurisdiction, String version, LocalDate effectiveFrom) {}

    /** Quittance : coût de police nul sans barème. */
    public record SaleInvoice(
            BigDecimal netPremium, BigDecimal policyFee, List<SaleTax> taxes, BigDecimal rounding, BigDecimal total) {

        public SaleInvoice {
            taxes = List.copyOf(taxes);
        }
    }

    public record SaleTax(String code, Map<String, String> label, BigDecimal rate, BigDecimal base, BigDecimal amount) {

        public SaleTax {
            label = Map.copyOf(label);
        }
    }

    public record SaleInstalment(
            int number,
            LocalDate dueDate,
            BigDecimal netPremium,
            BigDecimal policyFee,
            BigDecimal taxes,
            BigDecimal rounding,
            BigDecimal amount) {}
}
