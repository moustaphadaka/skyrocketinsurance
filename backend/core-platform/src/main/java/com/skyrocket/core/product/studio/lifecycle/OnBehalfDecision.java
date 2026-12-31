package com.skyrocket.core.product.studio.lifecycle;

/**
 * Recours d'un administrateur au nom du valideur attendu d'une action du circuit (ADR-0049).
 *
 * @param action action du circuit
 * @param allowed le recours est permis : l'action normale est refusée à l'administrateur pour son rôle ou pour la
 *     séparation des tâches, et la même règle passe sans eux (statut, porteur tiers, contrôles, empreintes)
 * @param onBehalfOf rôle remplacé : {@code LEGAL_REVIEWER}, {@code RISK_CARRIER}, ou {@code TENANT_ADMIN} pour la
 *     publication
 * @param fourEyesLifted la séparation des tâches visait l'administrateur
 */
public record OnBehalfDecision(StudioAction action, boolean allowed, String onBehalfOf, boolean fourEyesLifted) {}
