package com.skyrocket.core.policy;

import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.common.web.Languages;
import com.skyrocket.core.document.DocumentBlock;
import com.skyrocket.core.document.DocumentBlock.Fact;
import com.skyrocket.core.document.DocumentBlock.Facts;
import com.skyrocket.core.document.DocumentBlock.Heading;
import com.skyrocket.core.document.DocumentBlock.Paragraph;
import com.skyrocket.core.document.DocumentBlock.Table;
import com.skyrocket.core.document.DocumentContent;
import com.skyrocket.core.party.Party;
import com.skyrocket.core.product.Offer;
import com.skyrocket.core.product.Offer.OfferCoverage;
import com.skyrocket.core.product.Offer.OfferPlan;
import com.skyrocket.core.product.SalePrice;
import com.skyrocket.core.product.SalePrice.SaleTax;
import com.skyrocket.core.quote.Quote;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;

/**
 * Contenu des documents remis au client à l'émission (§5.6, §5.8), dans sa langue préférée : les conditions
 * particulières (contrat, assuré, période, formule et garanties, prime, déclarations) et la quittance de la première
 * échéance (détail de la prime et règlement). Montants groupés par milliers (« 1 234 567 GNF »), dates jj/mm/aaaa, heures
 * en UTC.
 */
final class PolicyDocuments {

    static final String SCHEDULE = "POLICY_SCHEDULE";
    static final String INVOICE = "INVOICE";

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    private PolicyDocuments() {}

    /** Nom du fichier des conditions particulières. */
    static String scheduleFileName(Policy policy, String language) {
        return policy.number() + (english(language) ? "-policy-schedule.pdf" : "-conditions-particulieres.pdf");
    }

    /** Nom du fichier de la quittance. */
    static String invoiceFileName(Invoice invoice, String language) {
        return invoice.number() + (english(language) ? "-premium-receipt.pdf" : "-quittance.pdf");
    }

    static String scheduleTitle(String language) {
        return english(language) ? "Policy schedule" : "Conditions particulières";
    }

    static String invoiceTitle(String language) {
        return english(language) ? "Premium receipt" : "Quittance de prime";
    }

    static DocumentContent schedule(String brand, String language, Policy policy, Party party, Quote quote,
            Offer offer) {
        Text t = new Text(language);
        SalePrice price = policy.price();
        OfferPlan plan = offer.plans().stream()
                .filter(candidate -> candidate.code().equals(policy.plan()))
                .findFirst()
                .orElse(null);
        List<DocumentBlock> blocks = new ArrayList<>();
        blocks.add(new Heading(t.of("Contrat", "Policy")));
        blocks.add(new Facts(List.of(
                new Fact(t.of("Numéro de contrat", "Policy number"), policy.number()),
                new Fact(t.of("Devis d'origine", "Originating quote"), policy.quoteReference()),
                new Fact(t.of("Produit", "Product"), offer.productName().in(language) + " (" + policy.productCode()
                        + " " + policy.versionNumber() + ")"),
                new Fact(t.of("Formule", "Plan"), plan == null ? policy.plan() : plan.name().in(language)),
                new Fact(t.of("Émis le", "Issued on"), dateTime(policy.issuedAt(), t)))));
        blocks.add(new Heading(t.of("Souscripteur et assuré", "Policyholder and insured")));
        List<Fact> insured = new ArrayList<>();
        insured.add(new Fact(t.of("Nom", "Name"), policy.partyName()));
        if (party.primaryPhone() != null) {
            insured.add(new Fact(t.of("Téléphone", "Phone"), party.primaryPhone()));
        }
        if (party.address() != null && party.address().line() != null) {
            insured.add(new Fact(t.of("Adresse", "Address"), party.address().line()));
        }
        blocks.add(new Facts(insured));
        blocks.add(new Heading(t.of("Période de garantie", "Period of cover")));
        blocks.add(new Facts(List.of(
                new Fact(t.of("Prise d'effet", "Start"), dateTime(policy.startsAt(), t)),
                new Fact(t.of("Dernier jour couvert", "Last day covered"), DAY.format(policy.endsOn())),
                new Fact(t.of("Durée", "Term"), price.termMonths() + t.of(" mois", " months")))));
        blocks.add(new Heading(t.of("Garanties", "Cover")));
        Map<String, OfferCoverage> coverages = plan == null
                ? Map.of()
                : plan.coverages().stream().collect(Collectors.toMap(OfferCoverage::code, Function.identity()));
        blocks.add(new Table(
                List.of(t.of("Garantie", "Cover"), t.of("Inclusion", "Inclusion"), t.of("Prime nette", "Net premium")),
                price.coverages().stream()
                        .map(coverage -> {
                            OfferCoverage named = coverages.get(coverage.code());
                            String name = named == null ? coverage.code() : named.name().in(language);
                            String inclusion = named != null && named.included()
                                    ? t.of("Incluse", "Included")
                                    : t.of("Option choisie", "Selected option");
                            return List.of(name, inclusion, money(coverage.premium(), price.currency()));
                        })
                        .toList()));
        blocks.add(new Heading(t.of("Prime", "Premium")));
        List<Fact> premium = new ArrayList<>();
        premium.add(new Fact(t.of("Prime nette", "Net premium"), money(price.invoice().netPremium(), price.currency())));
        premium.add(new Fact(t.of("Accessoires (coût de police)", "Policy fee"),
                money(price.invoice().policyFee(), price.currency())));
        for (SaleTax tax : price.invoice().taxes()) {
            premium.add(new Fact(taxLabel(tax, language), money(tax.amount(), price.currency())));
        }
        premium.add(new Fact(t.of("Arrondi", "Rounding"), money(price.invoice().rounding(), price.currency())));
        premium.add(new Fact(t.of("Prime TTC", "Total premium"), money(price.invoice().total(), price.currency())));
        blocks.add(new Facts(premium));
        if (price.schedule().size() > 1) {
            blocks.add(new Table(
                    List.of(t.of("Échéance", "Instalment"), t.of("Date", "Due date"), t.of("Montant", "Amount")),
                    price.schedule().stream()
                            .map(instalment -> List.of(String.valueOf(instalment.number()),
                                    DAY.format(instalment.dueDate()), money(instalment.amount(), price.currency())))
                            .toList()));
        }
        if (quote.declaration() != null && !quote.declaration().answers().isEmpty()) {
            blocks.add(new Heading(t.of("Déclarations du souscripteur", "Policyholder's declarations")));
            blocks.add(new Table(
                    List.of(t.of("Question", "Question"), t.of("Réponse", "Answer")),
                    quote.declaration().answers().stream()
                            .map(answer -> List.of(answer.label().in(language), answer(answer, t)))
                            .toList()));
            blocks.add(new Paragraph(t.of(
                    "Déclarations recueillies le " + dateTime(quote.declaration().declaredAt(), t) + ", avant"
                            + " l'acceptation du devis. Le souscripteur en certifie l'exactitude : toute réticence"
                            + " ou fausse déclaration peut entraîner la nullité du contrat ou la réduction de"
                            + " l'indemnité.",
                    "Declarations taken on " + dateTime(quote.declaration().declaredAt(), t) + ", before the quote"
                            + " was accepted. The policyholder certifies them as accurate: any concealment or false"
                            + " statement may void the policy or reduce the indemnity.")));
        }
        blocks.add(new Paragraph(t.of(
                "Le présent contrat est régi par les conditions générales du produit " + policy.productCode()
                        + " version " + policy.versionNumber() + " et par les présentes conditions particulières,"
                        + " qui prévalent en cas de contradiction.",
                "This policy is governed by the general conditions of product " + policy.productCode()
                        + " version " + policy.versionNumber() + " and by this schedule, which prevails in case of"
                        + " conflict.")));
        return new DocumentContent(language, brand, scheduleTitle(language), policy.number(), blocks);
    }

    static DocumentContent invoice(String brand, String language, Invoice invoice, Policy policy) {
        Text t = new Text(language);
        String currency = invoice.currency();
        List<DocumentBlock> blocks = new ArrayList<>();
        blocks.add(new Facts(List.of(
                new Fact(t.of("Quittance n°", "Receipt no."), invoice.number()),
                new Fact(t.of("Contrat", "Policy"), policy.number()),
                new Fact(t.of("Assuré", "Insured"), policy.partyName()),
                new Fact(t.of("Échéance", "Instalment"), invoice.instalment() + " / " + invoice.instalments()),
                new Fact(t.of("Date d'échéance", "Due date"), DAY.format(invoice.dueDate())),
                new Fact(t.of("Émise le", "Issued on"), dateTime(invoice.issuedAt(), t)))));
        blocks.add(new Heading(t.of("Détail de la prime", "Premium breakdown")));
        blocks.add(new Facts(List.of(
                new Fact(t.of("Prime nette", "Net premium"), money(invoice.netPremium(), currency)),
                new Fact(t.of("Accessoires (coût de police)", "Policy fee"), money(invoice.policyFee(), currency)),
                new Fact(t.of("Taxes", "Taxes"), money(invoice.taxes(), currency)),
                new Fact(t.of("Arrondi", "Rounding"), money(invoice.rounding(), currency)),
                new Fact(t.of("Total", "Total"), money(invoice.total(), currency)))));
        if (!invoice.taxLines().isEmpty()) {
            blocks.add(new Table(
                    List.of(t.of("Taxe", "Tax"), t.of("Base", "Base"), t.of("Montant", "Amount")),
                    invoice.taxLines().stream()
                            .map(tax -> List.of(taxLabel(tax, language), money(tax.base(), currency),
                                    money(tax.amount(), currency)))
                            .toList()));
        }
        blocks.add(new Heading(t.of("Règlement", "Payment")));
        List<Fact> payment = new ArrayList<>();
        payment.add(new Fact(t.of("Statut", "Status"), t.of("Payée", "Paid")));
        payment.add(new Fact(t.of("Moyen", "Method"), method(invoice.paymentMethod(), t)));
        payment.add(new Fact(t.of("Référence du paiement", "Payment reference"), invoice.paymentReference()));
        if (invoice.transactionId() != null) {
            payment.add(new Fact(t.of("Transaction", "Transaction"), invoice.transactionId()));
        }
        if (invoice.paidAt() != null) {
            payment.add(new Fact(t.of("Payée le", "Paid on"), dateTime(invoice.paidAt(), t)));
        }
        blocks.add(new Facts(payment));
        blocks.add(new Paragraph(t.of(
                "Quittance délivrée pour la prime de l'échéance indiquée du contrat " + policy.number()
                        + ", réglée par le paiement " + invoice.paymentReference() + ".",
                "Receipt issued for the premium of the stated instalment of policy " + policy.number()
                        + ", settled by payment " + invoice.paymentReference() + ".")));
        return new DocumentContent(language, brand, invoiceTitle(language), invoice.number(), blocks);
    }

    /** « 1 234 567 GNF » : milliers séparés par une espace, décimales seulement si le montant en porte. */
    static String money(BigDecimal amount, String currency) {
        DecimalFormatSymbols symbols = new DecimalFormatSymbols(Locale.ROOT);
        symbols.setGroupingSeparator(' ');
        return new DecimalFormat("#,##0.##", symbols).format(amount) + " " + currency;
    }

    private static String dateTime(Instant instant, Text t) {
        var at = instant.atZone(ZoneOffset.UTC);
        return DAY.format(at) + t.of(" à ", " at ") + TIME.format(at) + " (UTC)";
    }

    private static String taxLabel(SaleTax tax, String language) {
        String label = tax.label().getOrDefault(language, tax.label().getOrDefault(Languages.FRENCH, tax.code()));
        return tax.rate() == null ? label : label + " (" + tax.rate().stripTrailingZeros().toPlainString() + " %)";
    }

    private static String answer(Quote.DeclaredAnswer answer, Text t) {
        if (answer.answerLabel() != null) {
            return answer.answerLabel().in(t.language);
        }
        JsonNode value = answer.answer();
        if (value == null || value.isNull()) {
            return "";
        }
        if (value.isBoolean()) {
            return value.booleanValue() ? t.of("Oui", "Yes") : t.of("Non", "No");
        }
        if (value.isNumber()) {
            return value.decimalValue().stripTrailingZeros().toPlainString();
        }
        return value.isString() ? value.stringValue() : value.toString();
    }

    private static String method(String method, Text t) {
        return switch (method) {
            case "CASH" -> t.of("Espèces", "Cash");
            case "BANK_TRANSFER" -> t.of("Virement bancaire", "Bank transfer");
            case "CHEQUE" -> t.of("Chèque", "Cheque");
            case "ORANGE_MONEY" -> "Orange Money";
            default -> method;
        };
    }

    private static boolean english(String language) {
        return Languages.ENGLISH.equals(language);
    }

    /** Choix du libellé dans la langue du document. */
    private record Text(String language) {
        String of(String fr, String en) {
            return english(language) ? en : fr;
        }
    }
}
