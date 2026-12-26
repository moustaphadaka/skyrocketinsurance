package com.skyrocket.core.task;

import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Tâche à ouvrir par un module.
 *
 * @param kind type, qui fixe le délai
 * @param title titre bilingue : « Revue juridique de AUTO-PART-GN 1.0 »
 * @param subjectType type de l'objet concerné : {@code PRODUCT_VERSION}, {@code DELEGATION}
 * @param subjectId identifiant de l'objet concerné
 * @param subjectLabel libellé lisible de l'objet
 * @param link chemin de l'écran où faire l'action : {@code /produits/atelier/AUTO-PART-GN/1.0}
 * @param queue file (rôle métier) dont chaque titulaire peut prendre la tâche ; {@code null} pour une tâche confiée
 *     directement à une personne
 * @param assignee identifiant de la personne à qui la tâche est confiée dès l'ouverture ; {@code null} pour une tâche
 *     de file
 * @param excludedSubjects sujets ({@code sub}) écartés par la séparation des tâches
 * @param excludedUsernames identifiants écartés par la séparation des tâches
 * @param due délai propre à cette tâche (délai du produit, par exemple) ; {@code null} pour le délai du type
 */
public record OpenTask(
        TaskKind kind,
        LocalizedMessage title,
        String subjectType,
        UUID subjectId,
        String subjectLabel,
        String link,
        String queue,
        String assignee,
        Set<String> excludedSubjects,
        Set<String> excludedUsernames,
        Duration due) {

    public OpenTask {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(title, "title");
        excludedSubjects = excludedSubjects == null ? Set.of() : Set.copyOf(excludedSubjects);
        excludedUsernames = excludedUsernames == null ? Set.of() : Set.copyOf(excludedUsernames);
        if (queue == null && assignee == null) {
            throw new IllegalArgumentException("Une tâche a une file ou une personne");
        }
        if (due != null && (due.isNegative() || due.isZero())) {
            throw new IllegalArgumentException("Le délai d'une tâche est positif");
        }
    }

    /** Tâche au délai de son type. */
    public OpenTask(TaskKind kind, LocalizedMessage title, String subjectType, UUID subjectId, String subjectLabel,
            String link, String queue, String assignee, Set<String> excludedSubjects, Set<String> excludedUsernames) {
        this(kind, title, subjectType, subjectId, subjectLabel, link, queue, assignee, excludedSubjects,
                excludedUsernames, null);
    }

    /** Tâche de file, sans personne désignée. */
    public OpenTask(TaskKind kind, LocalizedMessage title, String subjectType, UUID subjectId, String subjectLabel,
            String link, String queue, Set<String> excludedSubjects, Set<String> excludedUsernames) {
        this(kind, title, subjectType, subjectId, subjectLabel, link, queue, null, excludedSubjects, excludedUsernames,
                null);
    }
}
