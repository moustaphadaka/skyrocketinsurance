package com.skyrocket.core.claims;

import com.skyrocket.core.product.LocalizedText;
import com.skyrocket.core.referential.JurisdictionPack.ClaimDeclaration;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * Vérification automatique de la garantie d'un sinistre déclaré (§6.2, Java pur) : six questions, chacune avec son
 * résultat et son explication, puis la décision d'ouvrir le dossier sans intervention. Les dates s'entendent en UTC,
 * comme le reste du contrat.
 */
public final class CoverageChecks {

    private static final DateTimeFormatter FR_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter FR_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy 'à' HH:mm");
    private static final DateTimeFormatter EN_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private CoverageChecks() {}

    /**
     * Ce qu'il faut savoir du sinistre et du contrat pour vérifier la garantie.
     *
     * @param statusOnLossDay état du contrat le jour du sinistre, tel que connu à la déclaration ({@code IN_FORCE},
     *     {@code SUSPENDED}…), null si aucune période du contrat ne couvre ce jour
     * @param invoices quittances de prime du contrat
     * @param coverages garanties souscrites, avec leur nature
     * @param declaration délai légal de déclaration du pack, s'il en porte un
     * @param driverLicenceValid permis du conducteur valide, null si non renseigné
     * @param usageAsDeclared usage du bien conforme à la déclaration, null si non renseigné
     * @param earlyClaimDays seuil du sinistre précoce, en jours après la prise d'effet
     */
    public record CheckInput(
            ClaimNature nature,
            Instant occurredAt,
            Instant declaredAt,
            Instant policyStartsAt,
            String statusOnLossDay,
            List<DueInvoice> invoices,
            List<SubscribedCoverage> coverages,
            Optional<ClaimDeclaration> declaration,
            Boolean driverLicenceValid,
            Boolean usageAsDeclared,
            int earlyClaimDays) {

        public CheckInput {
            invoices = List.copyOf(invoices);
            coverages = List.copyOf(coverages);
        }
    }

    /** Quittance de prime : numéro, échéance, annulation et instant du paiement (null si impayée). */
    public record DueInvoice(String number, LocalDate dueDate, boolean cancelled, Instant paidAt) {}

    /** Garantie souscrite : code, nom, nature, plafonds et franchises déjà mis en forme pour l'affichage. */
    public record SubscribedCoverage(String code, LocalizedText name, String nature, List<LocalizedText> limits,
            List<LocalizedText> deductibles) {

        public SubscribedCoverage {
            limits = List.copyOf(limits);
            deductibles = List.copyOf(deductibles);
        }
    }

    /** Les six vérifications, dans l'ordre de {@link CheckCode}. */
    public static List<CoverageCheck> evaluate(CheckInput input) {
        return List.of(inForce(input), premiumPaid(input), coverage(input), exclusion(input), declarationDelay(input),
                earlyClaim(input));
    }

    /** Le dossier s'ouvre sans intervention quand aucune vérification n'échoue ni ne demande de vérification. */
    public static boolean automatic(List<CoverageCheck> checks) {
        return checks.stream().allMatch(c -> c.outcome() == CheckOutcome.PASSED
                || c.outcome() == CheckOutcome.NOT_APPLICABLE);
    }

    /** Jours ouvrés, du lundi au vendredi, après le jour {@code occurred} et jusqu'au jour {@code declared} inclus. */
    public static int workingDaysBetween(LocalDate occurred, LocalDate declared) {
        int days = 0;
        for (LocalDate day = occurred.plusDays(1); !day.isAfter(declared); day = day.plusDays(1)) {
            if (day.getDayOfWeek() != DayOfWeek.SATURDAY && day.getDayOfWeek() != DayOfWeek.SUNDAY) {
                days++;
            }
        }
        return days;
    }

    private static CoverageCheck inForce(CheckInput input) {
        LocalDate day = day(input.occurredAt());
        if (input.occurredAt().isBefore(input.policyStartsAt())) {
            return new CoverageCheck(CheckCode.IN_FORCE, CheckOutcome.FAILED, LocalizedMessage.of(
                    "Le sinistre du " + frTime(input.occurredAt()) + " survient avant la prise d'effet du contrat ("
                            + frTime(input.policyStartsAt()) + ").",
                    "The loss on " + enTime(input.occurredAt()) + " occurs before the policy's start ("
                            + enTime(input.policyStartsAt()) + ")."));
        }
        String status = input.statusOnLossDay();
        if ("IN_FORCE".equals(status)) {
            return new CoverageCheck(CheckCode.IN_FORCE, CheckOutcome.PASSED, LocalizedMessage.of(
                    "Le contrat était en vigueur le " + FR_DATE.format(day) + ".",
                    "The policy was in force on " + day + "."));
        }
        String fr;
        String en;
        switch (status == null ? "" : status) {
            case "SUSPENDED" -> { fr = "suspendu"; en = "suspended"; }
            case "CANCELLED" -> { fr = "résilié"; en = "cancelled"; }
            case "VOID" -> { fr = "annulé"; en = "void"; }
            case "EXPIRED" -> { fr = "expiré"; en = "expired"; }
            default -> { fr = "hors de toute période de garantie"; en = "outside any period of cover"; }
        }
        return new CoverageCheck(CheckCode.IN_FORCE, CheckOutcome.FAILED, LocalizedMessage.of(
                "Le contrat n'était pas en vigueur le " + FR_DATE.format(day) + " : " + fr + ".",
                "The policy was not in force on " + day + ": " + en + "."));
    }

    private static CoverageCheck premiumPaid(CheckInput input) {
        LocalDate day = day(input.occurredAt());
        List<DueInvoice> unpaid = input.invoices().stream()
                .filter(i -> !i.cancelled() && !i.dueDate().isAfter(day))
                .filter(i -> i.paidAt() == null || i.paidAt().isAfter(input.occurredAt()))
                .toList();
        if (unpaid.isEmpty()) {
            return new CoverageCheck(CheckCode.PREMIUM_PAID, CheckOutcome.PASSED, LocalizedMessage.of(
                    "Les primes échues avant le sinistre étaient payées.", "Premiums due before the loss were paid."));
        }
        return new CoverageCheck(CheckCode.PREMIUM_PAID, CheckOutcome.WARNING, LocalizedMessage.of(
                "Prime non payée avant le sinistre : " + join(unpaid,
                        i -> "quittance " + i.number() + " échue le " + FR_DATE.format(i.dueDate()), ", ") + ".",
                "Premium not paid before the loss: " + join(unpaid,
                        i -> "invoice " + i.number() + " due on " + i.dueDate(), ", ") + "."));
    }

    private static CoverageCheck coverage(CheckInput input) {
        List<SubscribedCoverage> matching = input.coverages().stream()
                .filter(c -> input.nature().coverageNatures().contains(c.nature()))
                .toList();
        LocalizedMessage nature = input.nature().label();
        if (matching.isEmpty()) {
            return new CoverageCheck(CheckCode.COVERAGE, CheckOutcome.FAILED, LocalizedMessage.of(
                    "Aucune garantie souscrite ne répond à la nature « " + nature.fr() + " ».",
                    "No subscribed coverage answers the nature “" + nature.en() + "”."));
        }
        return new CoverageCheck(CheckCode.COVERAGE, CheckOutcome.PASSED, LocalizedMessage.of(
                "Garanties concernées : " + join(matching, c -> describe(c, "fr"), " ; ") + ".",
                "Relevant coverages: " + join(matching, c -> describe(c, "en"), "; ") + "."));
    }

    private static String describe(SubscribedCoverage coverage, String language) {
        boolean fr = !"en".equals(language);
        List<String> terms = new ArrayList<>();
        if (!coverage.limits().isEmpty()) {
            terms.add((fr ? "plafond : " : "limit: ") + join(coverage.limits(), t -> t.in(language), ", "));
        }
        if (!coverage.deductibles().isEmpty()) {
            terms.add((fr ? "franchise : " : "deductible: ") + join(coverage.deductibles(), t -> t.in(language), ", "));
        }
        String name = coverage.name().in(language);
        return terms.isEmpty() ? name : name + " (" + String.join(fr ? " ; " : "; ", terms) + ")";
    }

    private static CoverageCheck exclusion(CheckInput input) {
        if (input.driverLicenceValid() == null && input.usageAsDeclared() == null) {
            return new CoverageCheck(CheckCode.EXCLUSION, CheckOutcome.NOT_APPLICABLE, LocalizedMessage.of(
                    "Permis du conducteur et usage du bien non renseignés.", "Driver's licence and use not stated."));
        }
        List<String> fr = new ArrayList<>();
        List<String> en = new ArrayList<>();
        if (Boolean.FALSE.equals(input.driverLicenceValid())) {
            fr.add("conducteur sans permis valide");
            en.add("driver without a valid licence");
        }
        if (Boolean.FALSE.equals(input.usageAsDeclared())) {
            fr.add("usage non conforme à la déclaration");
            en.add("use not as declared");
        }
        if (fr.isEmpty()) {
            return new CoverageCheck(CheckCode.EXCLUSION, CheckOutcome.PASSED, LocalizedMessage.of(
                    "Aucune exclusion probable.", "No probable exclusion."));
        }
        return new CoverageCheck(CheckCode.EXCLUSION, CheckOutcome.WARNING, LocalizedMessage.of(
                "Exclusion probable : " + String.join(", ", fr) + ".",
                "Probable exclusion: " + String.join(", ", en) + "."));
    }

    private static CoverageCheck declarationDelay(CheckInput input) {
        if (input.declaration().isEmpty()) {
            return new CoverageCheck(CheckCode.DECLARATION_DELAY, CheckOutcome.NOT_APPLICABLE, LocalizedMessage.of(
                    "Le pack juridictionnel ne fixe pas de délai de déclaration.",
                    "The jurisdiction pack sets no declaration period."));
        }
        ClaimDeclaration declaration = input.declaration().get();
        int limit = input.nature() == ClaimNature.THEFT ? declaration.theftWorkingDays() : declaration.workingDays();
        int days = workingDaysBetween(day(input.occurredAt()), day(input.declaredAt()));
        if (days > limit) {
            return new CoverageCheck(CheckCode.DECLARATION_DELAY, CheckOutcome.WARNING, LocalizedMessage.of(
                    "Déclaration tardive : " + days + " jours ouvrés pour un délai de " + limit + ".",
                    "Late declaration: " + days + " working days for a " + limit + "-day period."));
        }
        return new CoverageCheck(CheckCode.DECLARATION_DELAY, CheckOutcome.PASSED, LocalizedMessage.of(
                "Déclaration dans le délai : " + days + (days > 1 ? " jours ouvrés" : " jour ouvré") + " sur " + limit
                        + ".",
                "Declared in time: " + days + (days == 1 ? " working day" : " working days") + " out of " + limit
                        + "."));
    }

    private static CoverageCheck earlyClaim(CheckInput input) {
        long days = Math.max(0, ChronoUnit.DAYS.between(day(input.policyStartsAt()), day(input.occurredAt())));
        String fr = days + (days > 1 ? " jours" : " jour");
        String en = days + (days == 1 ? " day" : " days");
        if (days < input.earlyClaimDays()) {
            return new CoverageCheck(CheckCode.EARLY_CLAIM, CheckOutcome.WARNING, LocalizedMessage.of(
                    "Sinistre précoce : " + fr + " après la prise d'effet (seuil : " + input.earlyClaimDays()
                            + " jours).",
                    "Early claim: " + en + " after the start (threshold: " + input.earlyClaimDays() + " days)."));
        }
        return new CoverageCheck(CheckCode.EARLY_CLAIM, CheckOutcome.PASSED, LocalizedMessage.of(
                "Sinistre survenu " + fr + " après la prise d'effet.", "Loss " + en + " after the start."));
    }

    private static LocalDate day(Instant instant) {
        return instant.atZone(ZoneOffset.UTC).toLocalDate();
    }

    private static String frTime(Instant instant) {
        return FR_TIME.format(instant.atZone(ZoneOffset.UTC));
    }

    private static String enTime(Instant instant) {
        return EN_TIME.format(instant.atZone(ZoneOffset.UTC));
    }

    private static <T> String join(List<T> items, Function<T, String> text, String separator) {
        return String.join(separator, items.stream().map(text).toList());
    }
}
