package com.skyrocket.core.claims;

import java.time.Instant;

/**
 * Changement d'état d'un sinistre : de {@code from} (null pour la déclaration) vers {@code to}, à l'instant {@code at},
 * par {@code by} ; {@code automatic} pour l'ouverture sans intervention, {@code reason} pour le motif d'une décision.
 */
public record ClaimTransition(ClaimStatus from, ClaimStatus to, Instant at, String by, boolean automatic,
        String reason) {}
