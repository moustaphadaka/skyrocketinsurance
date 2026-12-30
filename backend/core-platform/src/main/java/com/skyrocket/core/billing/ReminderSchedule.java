package com.skyrocket.core.billing;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;

/**
 * Relances d'une échéance (§5.7) : décalages en jours par rapport à la date d'échéance, négatifs avant (avis
 * d'échéance), positifs après (relance d'impayé). À chaque passe, au plus une relance : la plus récente qui est due,
 * si elle n'est pas faite et qu'aucune plus récente ne l'est. Les relances manquées ne se rattrapent pas.
 */
public final class ReminderSchedule {

    private ReminderSchedule() {}

    /**
     * Décalage à relancer aujourd'hui, vide s'il n'y en a pas.
     *
     * @param offsets décalages triés (voir {@link #parse})
     * @param sent décalages déjà relancés
     */
    public static OptionalInt next(LocalDate dueDate, LocalDate today, List<Integer> offsets, Set<Integer> sent) {
        Integer due = null;
        for (int offset : offsets) {
            if (!dueDate.plusDays(offset).isAfter(today)) {
                due = offset;
            }
        }
        if (due == null || sent.contains(due)) {
            return OptionalInt.empty();
        }
        int candidate = due;
        if (sent.stream().anyMatch(offset -> offset > candidate)) {
            return OptionalInt.empty();
        }
        return OptionalInt.of(candidate);
    }

    /** Décalages lus de la propriété : entiers non nuls séparés par des virgules, triés, sans doublon. */
    public static List<Integer> parse(String offsets) {
        return Arrays.stream(offsets.split(","))
                .map(String::strip)
                .filter(value -> !value.isEmpty())
                .map(ReminderSchedule::offset)
                .distinct()
                .sorted()
                .toList();
    }

    private static int offset(String value) {
        int offset;
        try {
            offset = Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Décalage de relance invalide : " + value, e);
        }
        if (offset == 0) {
            throw new IllegalArgumentException("Décalage de relance nul : 0 (avant l'échéance < 0, après > 0)");
        }
        return offset;
    }
}
