package com.skyrocket.core.policy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Contrat du portefeuille « À renouveler » (§5.7) : le contrat, son terme courant (numéro et premier jour couvert) et
 * sa proposition ouverte, absente tant qu'il reste à proposer.
 */
public record RenewalCandidate(PolicySummary policy, int term, LocalDate termStartsOn, PolicyRenewal renewal) {

    /** Clé de tri et de reprise : dernier jour couvert, prime TTC du terme courant (décroissante), contrat. */
    public record Key(LocalDate endsOn, BigDecimal total, UUID id) {

        static Key of(RenewalCandidate candidate) {
            return new Key(candidate.policy().endsOn(), candidate.policy().total(), candidate.policy().id());
        }

        /** Clé lue dans un curseur {@link #encode()} ; une clé mal formée lève une exception. */
        static Key parse(String value) {
            String[] parts = value.split("\\|", -1);
            if (parts.length != 3) {
                throw new IllegalArgumentException("Clé de reprise mal formée : " + value);
            }
            return new Key(LocalDate.parse(parts[0]), new BigDecimal(parts[1]), UUID.fromString(parts[2]));
        }

        String encode() {
            return endsOn + "|" + total.toPlainString() + "|" + id;
        }
    }
}
