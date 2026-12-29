package com.skyrocket.core.policy;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Frise d'un contrat (§5.6, ADR-0006) : les périodes de dates d'effet pendant lesquelles il est en vigueur, suspendu ou
 * résilié, telles qu'une transaction les laisse. Java pur : chaque transition rend une nouvelle frise triée, ou refuse
 * (409 {@code INVALID_STATE_TRANSITION}) une transition que l'état à la date d'effet ne permet pas.
 *
 * <p>Une période en vigueur ou suspendue s'arrête au terme ({@code endsOn + 1}, exclu) ; une résiliation est sans fin.
 */
public final class PolicyTimeline {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private PolicyTimeline() {}

    /** État sur la période {@code [from, toExclusive)} ; {@code toExclusive} nul : sans fin. */
    public record Segment(PolicyStatus status, LocalDate from, LocalDate toExclusive) {

        boolean contains(LocalDate day) {
            return !day.isBefore(from) && (toExclusive == null || day.isBefore(toExclusive));
        }
    }

    /** Frise après une remise en vigueur, avec le terme éventuellement reporté. */
    public record Reinstated(List<Segment> segments, LocalDate endsOn) {}

    /** Frise d'un contrat émis : en vigueur du premier jour au dernier jour couvert inclus. */
    public static List<Segment> issued(LocalDate start, LocalDate endsOn) {
        return List.of(new Segment(PolicyStatus.IN_FORCE, start, endsOn.plusDays(1)));
    }

    /**
     * État au jour {@code on} : annulé à toute date si le contrat est annulé (nul depuis son début) ; sinon celui de la
     * période qui le contient ; avant la première période, en vigueur (garantie à venir) ; après la dernière, expiré.
     */
    public static PolicyStatus statusOn(List<Segment> segments, LocalDate on, LocalDate endsOn) {
        if (voided(segments)) {
            return PolicyStatus.VOID;
        }
        for (Segment segment : segments) {
            if (segment.contains(on)) {
                return segment.status();
            }
        }
        if (!segments.isEmpty() && on.isBefore(segments.getFirst().from())) {
            return PolicyStatus.IN_FORCE;
        }
        return on.isAfter(endsOn) ? PolicyStatus.EXPIRED : PolicyStatus.IN_FORCE;
    }

    /** Avenant à compter de {@code on} : le contrat doit y être en vigueur (409 sinon). */
    public static void requireInForce(List<Segment> segments, LocalDate on, LocalDate endsOn) {
        require(segments, on, endsOn, PolicyStatus.IN_FORCE, "modifier", "endorse");
    }

    /**
     * Renouvellement : le contrat doit être en vigueur à son dernier jour couvert {@code endsOn} ; la période suivante,
     * en vigueur, court du lendemain au nouveau dernier jour couvert {@code newEndsOn} inclus.
     */
    public static List<Segment> renew(List<Segment> segments, LocalDate endsOn, LocalDate newEndsOn) {
        require(segments, endsOn, endsOn, PolicyStatus.IN_FORCE, "renouveler", "renew");
        List<Segment> result = new ArrayList<>(segments);
        result.add(new Segment(PolicyStatus.IN_FORCE, endsOn.plusDays(1), newEndsOn.plusDays(1)));
        result.sort(Comparator.comparing(Segment::from));
        return List.copyOf(result);
    }

    /** Suspension à compter de {@code from} : le contrat doit y être en vigueur. */
    public static List<Segment> suspend(List<Segment> segments, LocalDate from, LocalDate endsOn) {
        require(segments, from, endsOn, PolicyStatus.IN_FORCE, "suspendre", "suspend");
        return replaceFrom(segments, from, new Segment(PolicyStatus.SUSPENDED, from, endsOn.plusDays(1)));
    }

    /**
     * Remise en vigueur à compter de {@code from} : le contrat doit y être suspendu. Avec {@code extendTerm}, le terme
     * est reporté du nombre de jours de suspension.
     */
    public static Reinstated reinstate(List<Segment> segments, LocalDate from, LocalDate endsOn, boolean extendTerm) {
        require(segments, from, endsOn, PolicyStatus.SUSPENDED, "remettre en vigueur", "reinstate");
        Segment suspension = segments.stream().filter(segment -> segment.contains(from)).findFirst().orElseThrow();
        LocalDate newEnd = extendTerm
                ? endsOn.plusDays(java.time.temporal.ChronoUnit.DAYS.between(suspension.from(), from))
                : endsOn;
        return new Reinstated(
                replaceFrom(segments, from, new Segment(PolicyStatus.IN_FORCE, from, newEnd.plusDays(1))), newEnd);
    }

    /** Résiliation à compter de {@code from} : le contrat doit y être en vigueur ou suspendu. */
    public static List<Segment> cancel(List<Segment> segments, LocalDate from) {
        if (voided(segments)) {
            throw refused(PolicyStatus.VOID, from, "résilier", "cancel");
        }
        Segment at = segments.stream().filter(segment -> segment.contains(from)).findFirst().orElse(null);
        if (at == null || at.status() == PolicyStatus.CANCELLED) {
            throw refused(at == null ? PolicyStatus.EXPIRED : at.status(), from, "résilier", "cancel");
        }
        return replaceFrom(segments, from, new Segment(PolicyStatus.CANCELLED, from, null));
    }

    /**
     * Annulation : le contrat devient nul depuis son début {@code start}, sans fin, quelles que soient ses périodes. Un
     * contrat déjà annulé est refusé ; l'erreur d'émission l'est aussi dès la prise d'effet ({@code today} au début ou
     * après), puisqu'elle n'est possible qu'avant effet.
     */
    public static List<Segment> annul(List<Segment> segments, LocalDate start, LocalDate today,
            AnnulmentReason reason) {
        if (voided(segments)) {
            throw refused(PolicyStatus.VOID, today, "annuler", "annul");
        }
        if (reason == AnnulmentReason.ISSUANCE_ERROR && !today.isBefore(start)) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    "Impossible d'annuler le contrat pour erreur d'émission : sa garantie a pris effet le "
                            + DAY.format(start) + ". Résiliez-le, ou faites constater la nullité.",
                    "Cannot annul the policy for an issuance error: its cover started on " + start
                            + ". Cancel it, or have it declared null."));
        }
        return List.of(new Segment(PolicyStatus.VOID, start, null));
    }

    private static boolean voided(List<Segment> segments) {
        return segments.stream().anyMatch(segment -> segment.status() == PolicyStatus.VOID);
    }

    private static void require(
            List<Segment> segments, LocalDate on, LocalDate endsOn, PolicyStatus expected, String fr, String en) {
        PolicyStatus status = voided(segments) ? PolicyStatus.VOID : segments.stream()
                .filter(segment -> segment.contains(on)).findFirst()
                .map(Segment::status)
                .orElse(on.isAfter(endsOn) ? PolicyStatus.EXPIRED : null);
        if (status != expected) {
            throw refused(status, on, fr, en);
        }
    }

    private static BusinessException refused(PolicyStatus status, LocalDate on, String fr, String en) {
        String state = status == null ? "hors de la période du contrat" : label(status);
        String stateEn = status == null ? "outside the policy period" : status.name();
        return new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                "Impossible de " + fr + " le contrat au " + DAY.format(on) + " : il est " + state + " à cette date.",
                "Cannot " + en + " the policy on " + on + ": it is " + stateEn + " on that date."));
    }

    private static String label(PolicyStatus status) {
        return switch (status) {
            case IN_FORCE -> "en vigueur";
            case SUSPENDED -> "suspendu";
            case CANCELLED -> "résilié";
            case EXPIRED -> "expiré";
            case VOID -> "annulé";
        };
    }

    /** Garde les périodes avant {@code from} (coupées à {@code from}) et ajoute {@code next} à partir de là. */
    private static List<Segment> replaceFrom(List<Segment> segments, LocalDate from, Segment next) {
        List<Segment> result = new ArrayList<>();
        for (Segment segment : segments) {
            if (!segment.from().isBefore(from)) {
                continue;
            }
            boolean cut = segment.toExclusive() == null || segment.toExclusive().isAfter(from);
            result.add(cut ? new Segment(segment.status(), segment.from(), from) : segment);
        }
        result.add(next);
        result.sort(Comparator.comparing(Segment::from));
        return List.copyOf(result);
    }
}
