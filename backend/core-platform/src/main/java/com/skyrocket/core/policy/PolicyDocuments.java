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
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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
    static final String ENDORSEMENT = "ENDORSEMENT";
    static final String SCHEDULE_DUPLICATE = "POLICY_SCHEDULE_DUPLICATE";
    static final String INSTALMENT_RECEIPT = "INSTALMENT_RECEIPT";
    static final String REFUND_RECEIPT = "REFUND_RECEIPT";
    static final String FORMAL_NOTICE = "FORMAL_NOTICE";

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    private PolicyDocuments() {}

    /** Nom du fichier des conditions particulières. */
    static String scheduleFileName(Policy policy, String language) {
        return policy.number() + (english(language) ? "-policy-schedule.pdf" : "-conditions-particulieres.pdf");
    }

    /** Nom du fichier d'un duplicata des conditions particulières. */
    static String scheduleDuplicateFileName(Policy policy, String language) {
        return policy.number() + (english(language) ? "-policy-schedule-duplicate.pdf"
                : "-conditions-particulieres-duplicata.pdf");
    }

    /** Nom du fichier de la quittance. */
    static String invoiceFileName(Invoice invoice, String language) {
        return invoice.number() + (english(language) ? "-premium-receipt.pdf" : "-quittance.pdf");
    }

    /** Nom du fichier de la mise en demeure d'une échéance impayée. */
    static String formalNoticeFileName(Invoice invoice, String language) {
        return invoice.number() + (english(language) ? "-formal-notice.pdf" : "-mise-en-demeure.pdf");
    }

    static String refundFileName(Invoice invoice, String language) {
        return invoice.number() + (english(language) ? "-refund-receipt.pdf" : "-quittance-remboursement.pdf");
    }

    /** Nom du fichier de l'avenant, numéroté comme sa transaction. */
    static String endorsementFileName(Policy policy, int sequence, String language) {
        return policy.number() + (english(language) ? "-endorsement-" : "-avenant-") + sequence + ".pdf";
    }

    static String endorsementTitle(String language) {
        return english(language) ? "Endorsement" : "Avenant";
    }

    /**
     * Avenant d'une transaction de gestion (§5.6) : contrat, assuré, nature, date d'effet, motif et note, ristourne,
     * terme du contrat après la transaction, enregistrement.
     */
    static DocumentContent endorsement(String brand, String language, Policy policy, PolicyTransaction transaction) {
        return endorsement(brand, language, policy, transaction, null, null);
    }

    /**
     * Avenant d'une transaction ; pour un avenant tarifé ({@code amendment} non nul), en plus : réponses changées
     * (libellés des questions de {@code offer}, avant → après), formule et garanties si elles changent, prime annuelle
     * TTC avant et après et différence au prorata.
     */
    static DocumentContent endorsement(String brand, String language, Policy policy, PolicyTransaction transaction,
            PolicyEndorsement amendment, Offer offer) {
        Text t = new Text(language);
        List<Fact> facts = new ArrayList<>();
        facts.add(new Fact(t.of("Avenant n°", "Endorsement no."), policy.number() + "-" + transaction.sequence()));
        facts.add(new Fact(t.of("Contrat", "Policy"), policy.number()));
        facts.add(new Fact(t.of("Assuré", "Insured"), policy.partyName()));
        facts.add(new Fact(t.of("Nature", "Type"), transactionType(transaction.type(), t)));
        facts.add(new Fact(t.of("Date d'effet", "Effective date"), DAY.format(transaction.effectiveOn())
                + t.of(" à 00:00 (UTC)", " at 00:00 (UTC)")));
        if (transaction.reason() != null) {
            facts.add(new Fact(t.of("Motif", "Reason"), reason(transaction.reason(), t)));
        }
        if (transaction.note() != null) {
            facts.add(new Fact(t.of("Note", "Note"), transaction.note()));
        }
        if (transaction.refund() != null) {
            facts.add(new Fact(transaction.type() == PolicyTransactionType.ANNULMENT
                            ? t.of("Remboursement de la prime", "Premium refund")
                            : t.of("Ristourne de prime nette", "Net premium refund"),
                    money(transaction.refund(), transaction.currency())));
        }
        facts.add(new Fact(t.of("Dernier jour couvert", "Last day covered"), DAY.format(transaction.endsOn())));
        facts.add(new Fact(t.of("Enregistré le", "Recorded on"), dateTime(transaction.recordedAt(), t)));
        List<DocumentBlock> blocks = new ArrayList<>();
        blocks.add(new Facts(facts));
        if (amendment != null) {
            blocks.addAll(amendment(amendment, offer, t));
        }
        String day = DAY.format(transaction.effectiveOn());
        blocks.add(new Paragraph(switch (transaction.type()) {
            case CANCELLATION -> t.of(
                    "Le contrat " + policy.number() + " est résilié à compter du " + day + " : la garantie cesse ce"
                            + " jour-là à 00:00 (UTC) et l'attestation d'assurance est annulée à cet instant.",
                    "Policy " + policy.number() + " is cancelled from " + day + ": cover ends on that day at 00:00"
                            + " (UTC) and the insurance certificate is cancelled at that moment.");
            case SUSPENSION -> t.of(
                    "La garantie du contrat " + policy.number() + " est suspendue à compter du " + day + " à 00:00"
                            + " (UTC), jusqu'à sa remise en vigueur ; l'attestation d'assurance est annulée à cet"
                            + " instant.",
                    "Cover under policy " + policy.number() + " is suspended from " + day + " at 00:00 (UTC) until it"
                            + " is reinstated; the insurance certificate is cancelled at that moment.");
            case REINSTATEMENT -> t.of(
                    "La garantie du contrat " + policy.number() + " reprend le " + day + " à 00:00 (UTC) ; une"
                            + " nouvelle attestation d'assurance est délivrée jusqu'au dernier jour couvert.",
                    "Cover under policy " + policy.number() + " resumes on " + day + " at 00:00 (UTC); a new"
                            + " insurance certificate is issued up to the last day covered.");
            case NEW_BUSINESS -> t.of("Émission du contrat " + policy.number() + ".",
                    "Issue of policy " + policy.number() + ".");
            case ANNULMENT -> t.of(
                    "Le contrat " + policy.number() + " est annulé depuis son début, le " + day + " : il est réputé"
                            + " n'avoir jamais produit d'effet, et l'attestation d'assurance est annulée immédiatement.",
                    "Policy " + policy.number() + " is annulled from its start on " + day + ": it is deemed never"
                            + " to have taken effect, and the insurance certificate is cancelled immediately.");
            case DUPLICATE -> t.of("Duplicata délivré pour le contrat " + policy.number() + ".",
                    "Duplicate issued for policy " + policy.number() + ".");
            case ENDORSEMENT -> t.of(
                    "Le contrat " + policy.number() + " est modifié par avenant à compter du " + day + " à 00:00"
                            + " (UTC) ; ses autres conditions sont inchangées.",
                    "Policy " + policy.number() + " is amended by endorsement from " + day + " at 00:00 (UTC); its"
                            + " other terms are unchanged.");
            case RENEWAL -> t.of(
                    "Le contrat " + policy.number() + " est renouvelé du " + day + " au "
                            + DAY.format(transaction.endsOn()) + " inclus ; une nouvelle attestation d'assurance est"
                            + " délivrée pour cette période.",
                    "Policy " + policy.number() + " is renewed from " + day + " to "
                            + DAY.format(transaction.endsOn()) + " inclusive; a new insurance certificate is issued for"
                            + " that period.");
            case NON_RENEWAL -> t.of(
                    "Le contrat " + policy.number() + " n'est pas renouvelé : la garantie cesse à la fin du dernier"
                            + " jour couvert, le " + DAY.format(transaction.endsOn()) + ", et le contrat expire le "
                            + day + " à 00:00 (UTC).",
                    "Policy " + policy.number() + " is not renewed: cover ends at the end of the last day covered, "
                            + DAY.format(transaction.endsOn()) + ", and the policy expires on " + day + " at 00:00"
                            + " (UTC).");
        }));
        return new DocumentContent(language, brand, endorsementTitle(language),
                policy.number() + "-" + transaction.sequence(), blocks);
    }

    private static String transactionType(PolicyTransactionType type, Text t) {
        return switch (type) {
            case NEW_BUSINESS -> t.of("Affaire nouvelle", "New business");
            case SUSPENSION -> t.of("Suspension", "Suspension");
            case REINSTATEMENT -> t.of("Remise en vigueur", "Reinstatement");
            case CANCELLATION -> t.of("Résiliation", "Cancellation");
            case ANNULMENT -> t.of("Annulation", "Annulment");
            case DUPLICATE -> t.of("Duplicata", "Duplicate");
            case ENDORSEMENT -> t.of("Avenant", "Endorsement");
            case RENEWAL -> t.of("Renouvellement", "Renewal");
            case NON_RENEWAL -> t.of("Non-renouvellement", "Non-renewal");
        };
    }

    /** Libellé du motif de résiliation ou de suspension ; le code tel quel s'il est inconnu. */
    static String reason(String code, String language) {
        return reason(code, new Text(language));
    }

    private static String reason(String code, Text t) {
        return switch (code) {
            case "INSURED_REQUEST" -> t.of("Demande de l'assuré", "Insured's request");
            case "VEHICLE_SOLD" -> t.of("Vente du véhicule", "Vehicle sold");
            case "DEATH" -> t.of("Décès de l'assuré", "Death of the insured");
            case "NON_PAYMENT" -> t.of("Non-paiement de la prime", "Non-payment of premium");
            case "AFTER_CLAIM" -> t.of("Après sinistre", "After a claim");
            case "AGGRAVATION_REFUSED" -> t.of("Aggravation du risque refusée", "Refused aggravation of risk");
            case "VEHICLE_IMMOBILISED" -> t.of("Immobilisation du véhicule", "Vehicle off the road");
            case "UNPAID_PREMIUM" -> t.of("Prime impayée", "Unpaid premium");
            case "ISSUANCE_ERROR" -> t.of("Erreur d'émission", "Issuance error");
            case "NULLITY" -> t.of("Nullité (fausse déclaration intentionnelle)",
                    "Nullity (intentional misrepresentation)");
            case "LOST" -> t.of("Document perdu", "Document lost");
            case "STOLEN" -> t.of("Document volé", "Document stolen");
            case "DAMAGED" -> t.of("Document détérioré", "Document damaged");
            case "VEHICLE_CHANGE" -> t.of("Changement de véhicule", "Vehicle change");
            case "RISK_CHANGE" -> t.of("Modification du risque", "Change of risk");
            case "PLAN_CHANGE" -> t.of("Changement de formule", "Plan change");
            case "COVERAGE_CHANGE" -> t.of("Changement de garanties", "Coverage change");
            case "INSURER_DECISION" -> t.of("Décision de l'assureur", "Insurer's decision");
            default -> code;
        };
    }

    static String scheduleTitle(String language) {
        return english(language) ? "Policy schedule" : "Conditions particulières";
    }

    static String invoiceTitle(String language) {
        return english(language) ? "Premium receipt" : "Quittance de prime";
    }

    static DocumentContent schedule(String brand, String language, Policy policy, Party party, Quote quote,
            Offer offer) {
        return schedule(brand, language, policy, party, quote, offer, null);
    }

    /** Nom du fichier des conditions particulières d'un terme renouvelé. */
    static String renewalScheduleFileName(Policy policy, int term, String language) {
        return policy.number() + (english(language) ? "-policy-schedule-term-" : "-conditions-particulieres-terme-")
                + term + ".pdf";
    }

    /**
     * Conditions particulières d'un terme renouvelé (§5.7) : celles du contrat renouvelé, précédées du terme, de sa
     * période, de son mode et des conditions de vente revues ; sans les déclarations du devis d'origine.
     */
    static DocumentContent renewalSchedule(String brand, String language, Policy policy, Party party, Offer offer,
            PolicyRenewal renewal) {
        return schedule(brand, language, policy, party, null, offer, renewal);
    }

    private static DocumentContent schedule(String brand, String language, Policy policy, Party party, Quote quote,
            Offer offer, PolicyRenewal renewal) {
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
        if (renewal != null) {
            blocks.addAll(renewal(renewal, offer, t));
        }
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
                renewal == null
                        ? new Fact(t.of("Prise d'effet", "Start"), dateTime(policy.startsAt(), t))
                        : new Fact(t.of("Prise d'effet du terme", "Term start"),
                                dateTime(PolicyActs.midnight(renewal.startsOn()), t)),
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
        if (quote != null && quote.declaration() != null && !quote.declaration().answers().isEmpty()) {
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
        String title = renewal == null ? scheduleTitle(language)
                : scheduleTitle(language) + t.of(" — Renouvellement", " — Renewal");
        return new DocumentContent(language, brand, title, policy.number(), blocks);
    }

    /** Terme renouvelé : numéro, période, mode, version et conditions de vente revues. */
    private static List<DocumentBlock> renewal(PolicyRenewal renewal, Offer offer, Text t) {
        List<DocumentBlock> blocks = new ArrayList<>();
        blocks.add(new Heading(t.of("Renouvellement", "Renewal")));
        blocks.add(new Facts(List.of(
                new Fact(t.of("Terme n°", "Term no."), String.valueOf(renewal.term())),
                new Fact(t.of("Période du terme", "Term period"), t.of("du ", "from ") + DAY.format(renewal.startsOn())
                        + t.of(" au ", " to ") + DAY.format(renewal.endsOn()) + t.of(" inclus", " inclusive")),
                new Fact(t.of("Mode", "Mode"), renewal.mode() == RenewalMode.TACIT
                        ? t.of("Tacite reconduction", "Tacit renewal")
                        : t.of("Contrat temporaire renouvelé par paiement", "Temporary policy renewed by payment")),
                new Fact(t.of("Version du produit", "Product version"), renewal.versionNumber()))));
        if (!renewal.changes().isEmpty()) {
            blocks.add(new Table(List.of(t.of("Condition revue", "Revised condition"), t.of("Avant", "Before"),
                            t.of("Après", "After")),
                    renewal.changes().stream()
                            .map(change -> List.of(questionLabel(offer, change.question(), t),
                                    changedValue(offer, change.question(), change.before(), t),
                                    changedValue(offer, change.question(), change.after(), t)))
                            .toList()));
        }
        return blocks;
    }

    /**
     * Duplicata des conditions particulières (§5.6) : les termes figés du contrat rendus de nouveau, sous le titre et la
     * mention « Duplicata délivré le … » avec son motif.
     */
    static DocumentContent scheduleDuplicate(String brand, String language, Policy policy, Party party, Quote quote,
            Offer offer, Instant issuedAt, String reasonCode) {
        Text t = new Text(language);
        DocumentContent original = schedule(brand, language, policy, party, quote, offer);
        List<DocumentBlock> blocks = new ArrayList<>();
        blocks.add(new Facts(List.of(
                new Fact(t.of("Duplicata délivré le", "Duplicate issued on"),
                        DAY.format(issuedAt.atZone(ZoneOffset.UTC).toLocalDate())),
                new Fact(t.of("Motif", "Reason"), reason(reasonCode, t)))));
        blocks.addAll(original.blocks());
        return new DocumentContent(original.language(), original.brand(),
                original.title() + t.of(" — Duplicata", " — Duplicate"), original.reference(), blocks);
    }

    static DocumentContent invoice(String brand, String language, Invoice invoice, Policy policy) {
        Text t = new Text(language);
        String currency = invoice.currency();
        List<DocumentBlock> blocks = new ArrayList<>();
        blocks.add(new Facts(List.of(
                new Fact(t.of("Quittance n°", "Receipt no."), invoice.number()),
                new Fact(t.of("Contrat", "Policy"), policy.number()),
                new Fact(t.of("Assuré", "Insured"), policy.partyName()),
                invoice.endorsement() != null
                        ? new Fact(t.of("Avenant n°", "Endorsement no."), policy.number() + "-" + invoice.endorsement())
                        : new Fact(t.of("Échéance", "Instalment"), invoice.instalment() + " / " + invoice.instalments()),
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
        blocks.add(new Paragraph(invoice.endorsement() != null
                ? t.of("Quittance délivrée pour la prime complémentaire de l'avenant n°" + invoice.endorsement()
                                + " du contrat " + policy.number() + ", réglée par le paiement "
                                + invoice.paymentReference() + ".",
                        "Receipt issued for the additional premium of endorsement no. " + invoice.endorsement()
                                + " of policy " + policy.number() + ", settled by payment "
                                + invoice.paymentReference() + ".")
                : t.of("Quittance délivrée pour la prime de l'échéance indiquée du contrat " + policy.number()
                                + ", réglée par le paiement " + invoice.paymentReference() + ".",
                        "Receipt issued for the premium of the stated instalment of policy " + policy.number()
                                + ", settled by payment " + invoice.paymentReference() + ".")));
        return new DocumentContent(language, brand, invoiceTitle(language), invoice.number(), blocks);
    }

    /**
     * Quittance d'une échéance payée après l'émission : « Quittance d'échéance n/N » ; d'une prime d'avenant :
     * « Prime complémentaire — avenant n°k ».
     */
    static DocumentContent instalmentReceipt(String brand, String language, Invoice invoice, Policy policy) {
        DocumentContent receipt = invoice(brand, language, invoice, policy);
        String title = invoice.endorsement() != null
                ? (english(language) ? "Additional premium — endorsement no. " : "Prime complémentaire — avenant n°")
                        + invoice.endorsement()
                : (english(language) ? "Instalment receipt " : "Quittance d'échéance ") + invoice.instalment() + "/"
                        + invoice.instalments();
        return new DocumentContent(receipt.language(), receipt.brand(), title, receipt.reference(), receipt.blocks());
    }

    /** Quittance de remboursement effectué d'une résiliation ou d'une annulation. */
    static DocumentContent refundReceipt(String brand, String language, Invoice invoice, Policy policy) {
        Text t = new Text(language);
        String currency = invoice.currency();
        String origin = switch (invoice.refundOf()) {
            case ANNULMENT -> t.of("Annulation du contrat", "Policy annulment");
            case ENDORSEMENT -> t.of("Ristourne — avenant n°", "Refund — endorsement no. ") + invoice.endorsement();
            case CANCELLATION -> t.of("Résiliation du contrat", "Policy cancellation");
        };
        List<DocumentBlock> blocks = new ArrayList<>();
        blocks.add(new Facts(List.of(
                new Fact(t.of("Quittance n°", "Receipt no."), invoice.number()),
                new Fact(t.of("Contrat", "Policy"), policy.number()),
                new Fact(t.of("Assuré", "Insured"), policy.partyName()),
                new Fact(t.of("Origine", "Origin"), origin),
                new Fact(t.of("Émise le", "Issued on"), dateTime(invoice.issuedAt(), t)))));
        blocks.add(new Heading(t.of("Détail du remboursement", "Refund breakdown")));
        blocks.add(new Facts(List.of(
                new Fact(t.of("Prime nette", "Net premium"), money(invoice.netPremium(), currency)),
                new Fact(t.of("Accessoires (coût de police)", "Policy fee"), money(invoice.policyFee(), currency)),
                new Fact(t.of("Taxes", "Taxes"), money(invoice.taxes(), currency)),
                new Fact(t.of("Arrondi", "Rounding"), money(invoice.rounding(), currency)),
                new Fact(t.of("Total remboursé", "Total refunded"), money(invoice.total(), currency)))));
        blocks.add(new Heading(t.of("Remboursement", "Refund")));
        List<Fact> refund = new ArrayList<>();
        refund.add(new Fact(t.of("Statut", "Status"), t.of("Remboursée", "Refunded")));
        refund.add(new Fact(t.of("Moyen", "Method"), method(invoice.refundMethod(), t)));
        refund.add(new Fact(t.of("Référence", "Reference"), invoice.refundReference()));
        if (invoice.refundedAt() != null) {
            refund.add(new Fact(t.of("Remboursée le", "Refunded on"), dateTime(invoice.refundedAt(), t)));
        }
        blocks.add(new Facts(refund));
        blocks.add(new Paragraph(t.of(
                "Quittance délivrée pour le remboursement de " + money(invoice.total(), currency) + " au titre du contrat "
                        + policy.number() + ", effectué sous la référence " + invoice.refundReference() + ".",
                "Receipt issued for the refund of " + money(invoice.total(), currency) + " under policy "
                        + policy.number() + ", made under reference " + invoice.refundReference() + ".")));
        return new DocumentContent(language, brand, t.of("Quittance de remboursement", "Refund receipt"),
                invoice.number(), blocks);
    }

    /**
     * Mise en demeure d'une échéance impayée (art. 13 du Code CIMA, §5.8) : l'échéance due, la date de suspension de la
     * garantie à défaut de paiement, puis la résiliation du contrat {@code cancellationAfterDays} jours après.
     */
    static DocumentContent formalNotice(String brand, String language, Invoice invoice, Policy policy,
            LocalDate noticeOn, LocalDate suspensionOn, int cancellationAfterDays) {
        Text t = new Text(language);
        String currency = invoice.currency();
        String instalment = PolicyReceivables.instalment(invoice);
        String amount = money(invoice.total(), currency);
        List<DocumentBlock> blocks = new ArrayList<>();
        blocks.add(new Facts(List.of(
                new Fact(t.of("Contrat", "Policy"), policy.number()),
                new Fact(t.of("Assuré", "Insured"), policy.partyName()),
                new Fact(t.of("Quittance n°", "Invoice no."), invoice.number()),
                new Fact(t.of("Échéance", "Instalment"), instalment),
                new Fact(t.of("Montant dû", "Amount due"), amount),
                new Fact(t.of("Date d'échéance", "Due date"), DAY.format(invoice.dueDate())),
                new Fact(t.of("Mise en demeure du", "Notice dated"), DAY.format(noticeOn)))));
        blocks.add(new Heading(t.of("Mise en demeure", "Formal notice")));
        blocks.add(new Paragraph(t.of(
                "L'échéance " + instalment + " de votre contrat " + policy.number() + ", d'un montant de " + amount
                        + ", était à payer le " + DAY.format(invoice.dueDate()) + " et reste impayée à ce jour. Nous"
                        + " vous mettons en demeure de la payer.",
                "Instalment " + instalment + " of your policy " + policy.number() + ", amounting to " + amount
                        + ", was due on " + DAY.format(invoice.dueDate()) + " and is still unpaid. We hereby give you"
                        + " formal notice to pay it.")));
        blocks.add(new Paragraph(t.of(
                "À défaut de paiement, la garantie sera suspendue le " + DAY.format(suspensionOn)
                        + ", puis le contrat sera résilié " + cancellationAfterDays
                        + " jours après la suspension (article 13 du Code des assurances CIMA). Le paiement de"
                        + " l'échéance arrête la procédure ; payé après la suspension, il remet la garantie en vigueur"
                        + " le lendemain.",
                "Failing payment, cover will be suspended on " + DAY.format(suspensionOn)
                        + ", then the policy will be cancelled " + cancellationAfterDays
                        + " days after the suspension (article 13 of the CIMA Insurance Code). Paying the instalment"
                        + " stops the procedure; paid after the suspension, it reinstates cover the next day.")));
        return new DocumentContent(language, brand, t.of("Mise en demeure", "Formal notice"), invoice.number(),
                blocks);
    }

    /** Blocs d'un avenant tarifé : déclaration modifiée, formule et garanties, prime. */
    private static List<DocumentBlock> amendment(PolicyEndorsement amendment, Offer offer, Text t) {
        List<DocumentBlock> blocks = new ArrayList<>();
        String currency = amendment.priceAfter().currency();
        if (!amendment.changes().isEmpty()) {
            blocks.add(new Heading(t.of("Déclaration modifiée", "Amended declaration")));
            blocks.add(new Table(List.of(t.of("Question", "Question"), t.of("Avant", "Before"), t.of("Après", "After")),
                    amendment.changes().stream()
                            .map(change -> List.of(questionLabel(offer, change.question(), t),
                                    changedValue(offer, change.question(), change.before(), t),
                                    changedValue(offer, change.question(), change.after(), t)))
                            .toList()));
        }
        List<Fact> cover = new ArrayList<>();
        if (!amendment.planBefore().equals(amendment.planAfter())) {
            cover.add(new Fact(t.of("Formule", "Plan"), planName(offer, amendment.planBefore(), t) + " → "
                    + planName(offer, amendment.planAfter(), t)));
        }
        if (!Set.copyOf(amendment.optionsBefore()).equals(Set.copyOf(amendment.optionsAfter()))) {
            cover.add(new Fact(t.of("Garanties optionnelles", "Optional coverages"),
                    coverageNames(offer, amendment.optionsBefore(), t) + " → "
                            + coverageNames(offer, amendment.optionsAfter(), t)));
        }
        if (!cover.isEmpty()) {
            blocks.add(new Heading(t.of("Formule et garanties", "Plan and coverages")));
            blocks.add(new Facts(cover));
        }
        EndorsementPremium.Lines premium = amendment.premium();
        blocks.add(new Heading(t.of("Prime", "Premium")));
        blocks.add(new Facts(List.of(
                new Fact(t.of("Prime annuelle TTC avant", "Annual premium incl. taxes before"),
                        money(amendment.priceBefore().invoice().total(), currency)),
                new Fact(t.of("Prime annuelle TTC après", "Annual premium incl. taxes after"),
                        money(amendment.priceAfter().invoice().total(), currency)),
                new Fact(t.of("Prime nette au prorata", "Prorated net premium"), money(premium.netPremium(), currency)),
                new Fact(t.of("Taxes au prorata", "Prorated taxes"), money(premium.taxes(), currency)),
                new Fact(t.of("Arrondi", "Rounding"), money(premium.rounding(), currency)),
                new Fact(premium.total().signum() < 0
                                ? t.of("Ristourne", "Refund")
                                : t.of("Prime complémentaire", "Additional premium"),
                        money(premium.total().abs(), currency)))));
        return blocks;
    }

    private static Offer.OfferQuestion question(Offer offer, String code) {
        if (offer == null || offer.questionnaire() == null) {
            return null;
        }
        return offer.questionnaire().questions().stream()
                .filter(question -> question.code().equals(code)).findFirst().orElse(null);
    }

    private static String questionLabel(Offer offer, String code, Text t) {
        return questionLabel(offer, code, t.language);
    }

    /** Libellé d'une question (à défaut, de la variable) dans la langue donnée ; le code sans offre ni libellé. */
    static String questionLabel(Offer offer, String code, String language) {
        Offer.OfferQuestion question = question(offer, code);
        if (question != null) {
            return question.label().in(language);
        }
        return offer == null ? code : offer.variables().stream()
                .filter(variable -> variable.code().equals(code)).findFirst()
                .map(variable -> variable.label().in(language))
                .orElse(code);
    }

    private static String changedValue(Offer offer, String code, JsonNode value, Text t) {
        if (value == null || value.isNull()) {
            return "—";
        }
        Offer.OfferQuestion question = question(offer, code);
        if (question != null && value.isString() && question.option(value.stringValue()) != null) {
            return question.option(value.stringValue()).label().in(t.language);
        }
        if (value.isBoolean()) {
            return value.booleanValue() ? t.of("Oui", "Yes") : t.of("Non", "No");
        }
        if (value.isNumber()) {
            return value.decimalValue().stripTrailingZeros().toPlainString();
        }
        return value.isString() ? value.stringValue() : value.toString();
    }

    private static String planName(Offer offer, String code, Text t) {
        return offer == null ? code : offer.plans().stream()
                .filter(plan -> plan.code().equals(code)).findFirst()
                .map(plan -> plan.name().in(t.language))
                .orElse(code);
    }

    private static String coverageNames(Offer offer, List<String> codes, Text t) {
        if (codes.isEmpty()) {
            return t.of("aucune", "none");
        }
        return String.join(", ", codes.stream().map(code -> offer == null ? code : offer.plans().stream()
                .flatMap(plan -> plan.coverages().stream())
                .filter(coverage -> coverage.code().equals(code)).findFirst()
                .map(coverage -> coverage.name().in(t.language))
                .orElse(code)).toList());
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
