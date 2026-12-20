package com.skyrocket.core.product.studio.definition;

/**
 * Durée du contrat (§4.2, §4.3) : variable numérique qui donne le nombre de mois, entre 1 et 12. Sans ce
 * réglage, le contrat est annuel et le modèle n'a pas d'étape {@code DURATION}.
 */
public record PricingTerm(String variable) {}
