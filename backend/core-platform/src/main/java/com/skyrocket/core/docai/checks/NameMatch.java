package com.skyrocket.core.docai.checks;

/** Résultat du rapprochement de deux noms : score entre 0 et 1 et conclusion selon les seuils. */
public record NameMatch(double score, Outcome outcome) {

    /** Concordance, cas ambigu (arbitrage humain) ou discordance. */
    public enum Outcome {
        MATCH,
        AMBIGUOUS,
        MISMATCH
    }
}
