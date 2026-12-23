package com.skyrocket.core.org;

import com.skyrocket.kernel.error.LocalizedMessage;
import java.math.BigDecimal;

/**
 * Réponse à « puis-je ? » : autorisé ou non, la contrainte déterminante ({@code source}) et son plafond
 * ({@code limit}, absent s'il n'y en a pas), avec une explication bilingue.
 */
public record PermissionDecision(
        PermissionAction action, boolean allowed, DecisionSource source, BigDecimal limit, LocalizedMessage reason) {

    /** Contrainte qui décide : le rôle, la délégation de l'utilisateur, de son organisation, la convention, ou aucune. */
    public enum DecisionSource {
        ROLE,
        USER,
        ORGANIZATION,
        AGREEMENT,
        NONE
    }
}
