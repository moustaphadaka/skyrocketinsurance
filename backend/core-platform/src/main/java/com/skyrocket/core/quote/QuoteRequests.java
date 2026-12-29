package com.skyrocket.core.quote;

import com.skyrocket.core.product.Offer;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Contrôles de forme d'une saisie de devis contre l'offre de la version : toutes les erreurs levées ensemble. */
final class QuoteRequests {

    private QuoteRequests() {}

    /** Formule de l'offre portant ce code. */
    static Optional<Offer.OfferPlan> plan(Offer offer, String code) {
        return offer.plans().stream().filter(plan -> plan.code().equals(code)).findFirst();
    }

    /** Garanties optionnelles de la formule, demandables en option. */
    static List<String> optional(Offer.OfferPlan plan) {
        return plan.coverages().stream().filter(coverage -> !coverage.included()).map(Offer.OfferCoverage::code).toList();
    }

    /** Vérifie la formule, les options et la date d'effet (pas avant aujourd'hui). */
    static void checkRisk(QuoteInput input, Offer offer, LocalDate today, Violations violations) {
        Optional<Offer.OfferPlan> plan = Optional.empty();
        if (input.plan() == null || input.plan().isBlank()) {
            violations.required("/plan");
        } else if (offer != null) {
            plan = plan(offer, input.plan());
            if (plan.isEmpty()) {
                String allowed = String.join(", ", offer.plans().stream().map(Offer.OfferPlan::code).toList());
                violations.add("/plan", "UNKNOWN_VALUE",
                        "Formule inconnue : " + input.plan() + " (attendu : " + allowed + ").",
                        "Unknown plan: " + input.plan() + " (expected: " + allowed + ").");
            }
        }
        if (plan.isPresent()) {
            List<String> optional = optional(plan.get());
            List<String> seen = new ArrayList<>();
            for (int i = 0; i < input.options().size(); i++) {
                String option = input.options().get(i);
                if (!optional.contains(option)) {
                    violations.add("/options/" + i, "UNKNOWN_VALUE",
                            "La formule " + input.plan() + " ne propose pas l'option " + option + ".",
                            "Plan " + input.plan() + " does not offer option " + option + ".");
                } else if (seen.contains(option)) {
                    violations.add("/options/" + i, "DUPLICATE", "Option en double : " + option + ".",
                            "Duplicate option: " + option + ".");
                }
                seen.add(option);
            }
        }
        if (input.effectiveDate() == null) {
            violations.required("/effectiveDate");
        } else if (input.effectiveDate().isBefore(today)) {
            violations.add("/effectiveDate", "IN_THE_PAST",
                    "La date d'effet ne peut pas précéder aujourd'hui (" + today + ").",
                    "The effective date cannot be before today (" + today + ").");
        }
    }

    /** Avance admise de l'horloge de l'appareil sur celle du serveur. */
    static final Duration CLOCK_SKEW = Duration.ofMinutes(5);

    /** Âge au-delà duquel un brouillon saisi hors ligne n'est plus accepté : il est à ressaisir. */
    static final Duration OFFLINE_DRAFT_LIFETIME = Duration.ofDays(30);

    /** Vérifie l'heure de saisie hors ligne déclarée par l'appareil : ni future, ni de plus de 30 jours. */
    static void checkCapture(QuoteInput input, Instant now, Violations violations) {
        Instant captured = input.capturedOfflineAt();
        if (captured == null) {
            return;
        }
        if (captured.isAfter(now.plus(CLOCK_SKEW))) {
            violations.add("/capturedOfflineAt", "IN_THE_FUTURE",
                    "La date de saisie hors ligne est dans le futur : vérifiez l'heure de l'appareil.",
                    "The offline capture time is in the future: check the device's clock.");
        } else if (captured.isBefore(now.minus(OFFLINE_DRAFT_LIFETIME))) {
            violations.add("/capturedOfflineAt", "TOO_OLD",
                    "Ce brouillon a été saisi hors ligne il y a plus de 30 jours : ressaisissez le devis.",
                    "This draft was captured offline more than 30 days ago: enter the quote again.");
        }
    }

    /** Erreurs de forme, dans l'ordre des champs. */
    static final class Violations {

        private final List<FieldViolation> list = new ArrayList<>();

        void add(String pointer, String code, String fr, String en) {
            list.add(new FieldViolation(pointer, code, LocalizedMessage.of(fr, en)));
        }

        void add(FieldViolation violation) {
            list.add(violation);
        }

        void required(String pointer) {
            add(pointer, "REQUIRED", "Champ obligatoire.", "Required field.");
        }

        void throwIfAny() {
            if (!list.isEmpty()) {
                throw new BusinessException(ErrorCode.VALIDATION_FAILED, LocalizedMessage.of(
                                "La demande est invalide (" + list.size() + " erreur(s)) : voir errors.",
                                "The request is invalid (" + list.size() + " error(s)): see errors."),
                        List.copyOf(list), List.of());
            }
        }
    }
}
