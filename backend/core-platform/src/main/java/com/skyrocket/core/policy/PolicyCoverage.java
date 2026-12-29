package com.skyrocket.core.policy;

import com.skyrocket.core.policy.PolicyTimeline.Segment;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Couverture du contrat au jour {@code on}, telle que connue à l'instant {@code asOf} (lecture bi-temporelle,
 * ADR-0006) : état ce jour-là, dernier jour couvert connu alors et frise des périodes.
 */
public record PolicyCoverage(LocalDate on, Instant asOf, PolicyStatus status, LocalDate endsOn, List<Segment> periods) {

    public PolicyCoverage {
        periods = List.copyOf(periods);
    }
}
