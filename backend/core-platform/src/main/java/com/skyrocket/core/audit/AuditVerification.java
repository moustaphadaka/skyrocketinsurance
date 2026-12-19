package com.skyrocket.core.audit;

/**
 * Résultat de la vérification de la chaîne d'un locataire.
 *
 * @param valid vrai si aucune entrée n'a été modifiée, insérée ou supprimée
 * @param entriesChecked nombre d'entrées relues
 * @param firstInvalidSequence première séquence en défaut, ou {@code null} si la chaîne est intègre
 */
public record AuditVerification(boolean valid, long entriesChecked, Long firstInvalidSequence) {}
