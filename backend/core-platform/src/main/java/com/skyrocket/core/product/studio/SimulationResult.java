package com.skyrocket.core.product.studio;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.product.studio.pricing.CoveragePremium;
import com.skyrocket.core.product.studio.pricing.Instalment;
import com.skyrocket.core.product.studio.pricing.Invoice;
import com.skyrocket.core.product.studio.pricing.PricingResult;
import com.skyrocket.core.product.studio.pricing.TaxLine;
import com.skyrocket.core.product.studio.pricing.TraceStep;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Résultat d'une simulation ({@code SimulationResult} du contrat) : montants en chaînes décimales ; pack
 * juridictionnel appliqué et quittance, absents sans pack (quittance absente aussi pour un pack d'une autre
 * devise) ; durée en mois, échéancier de la quittance (vide sans quittance) et règles de souscription
 * déclenchées.
 */
record SimulationResult(
        String currency,
        String plan,
        List<CoverageView> coverages,
        Amount total,
        @JsonInclude(JsonInclude.Include.NON_NULL) PackReference pack,
        @JsonInclude(JsonInclude.Include.NON_NULL) InvoiceView invoice,
        int termMonths,
        List<InstalmentView> schedule,
        List<RuleView> rules) {

    /** Résultat dont les messages des règles déclenchées sont dans {@code language}. */
    static SimulationResult of(PricingResult result, String language) {
        String currency = result.currency().name();
        return new SimulationResult(
                currency,
                result.plan(),
                result.coverages().stream().map(coverage -> CoverageView.of(coverage, currency)).toList(),
                Amount.of(result.total(), currency),
                PackReference.of(result.pack()),
                result.invoice() == null ? null : InvoiceView.of(result.invoice(), currency),
                result.termMonths(),
                result.schedule().stream().map(instalment -> InstalmentView.of(instalment, currency)).toList(),
                result.rules().stream()
                        .map(rule -> new RuleView(rule.code(), rule.effect().name(), rule.message().in(language),
                                rule.level()))
                        .toList());
    }

    /** Échéance : rang, date d'exigibilité, part de prime nette, coût de police, taxes, arrondi signé, montant. */
    /** Règle de souscription déclenchée : code, effet, message dans la langue de la réponse, niveau d'un renvoi. */
    record RuleView(
            String code, String effect, String message, @JsonInclude(JsonInclude.Include.NON_NULL) Integer level) {}

    record InstalmentView(
            int number,
            LocalDate dueDate,
            Amount netPremium,
            Amount policyFee,
            Amount taxes,
            Amount rounding,
            Amount amount) {

        static InstalmentView of(Instalment instalment, String currency) {
            return new InstalmentView(
                    instalment.number(),
                    instalment.dueDate(),
                    Amount.of(instalment.netPremium(), currency),
                    Amount.of(instalment.policyFee(), currency),
                    Amount.of(instalment.taxes(), currency),
                    Amount.of(instalment.rounding(), currency),
                    Amount.of(instalment.amount(), currency));
        }
    }

    record Amount(String amount, String currency) {

        static Amount of(BigDecimal amount, String currency) {
            return amount == null ? null : new Amount(amount.toPlainString(), currency);
        }
    }

    /** Quittance : prime nette, coût de police (absent sans barème), taxes, arrondi signé et prime TTC. */
    record InvoiceView(
            Amount netPremium,
            @JsonInclude(JsonInclude.Include.NON_NULL) Amount policyFee,
            List<TaxView> taxes,
            Amount rounding,
            Amount total) {

        static InvoiceView of(Invoice invoice, String currency) {
            return new InvoiceView(
                    Amount.of(invoice.netPremium(), currency),
                    Amount.of(invoice.policyFee(), currency),
                    invoice.taxes().stream().map(tax -> TaxView.of(tax, currency)).toList(),
                    Amount.of(invoice.rounding(), currency),
                    Amount.of(invoice.total(), currency));
        }
    }

    /** Ligne de taxe : libellés du pack par langue, taux en chaîne décimale sans zéro inutile. */
    record TaxView(String code, Map<String, String> label, String rate, Amount base, Amount amount) {

        static TaxView of(TaxLine tax, String currency) {
            return new TaxView(
                    tax.code(),
                    tax.label(),
                    tax.rate().stripTrailingZeros().toPlainString(),
                    Amount.of(tax.base(), currency),
                    Amount.of(tax.amount(), currency));
        }
    }

    record CoverageView(String coverage, Amount premium, List<Step> trace) {

        static CoverageView of(CoveragePremium premium, String currency) {
            return new CoverageView(
                    premium.coverage(),
                    Amount.of(premium.premium(), currency),
                    premium.trace().stream().map(Step::of).toList());
        }
    }

    record Step(
            int index,
            String type,
            @JsonInclude(JsonInclude.Include.NON_NULL) String table,
            String into,
            String value,
            List<Integer> rows,
            List<String> factors,
            @JsonInclude(JsonInclude.Include.NON_NULL) String source,
            @JsonInclude(JsonInclude.Include.NON_NULL) String coefficient) {

        static Step of(TraceStep step) {
            return new Step(
                    step.index(),
                    step.type().name(),
                    step.table(),
                    step.into(),
                    plain(step.value()),
                    step.rows(),
                    step.factors(),
                    step.source(),
                    step.coefficient() == null ? null : plain(step.coefficient()));
        }

        private static String plain(BigDecimal value) {
            return value.stripTrailingZeros().toPlainString();
        }
    }
}
