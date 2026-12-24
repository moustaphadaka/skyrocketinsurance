package com.skyrocket.core.task;

import com.skyrocket.core.common.security.Actor;
import java.util.Set;
import java.util.UUID;

/**
 * Port des autres modules vers la corbeille. Chaque appel rejoint la transaction de l'appelant : une tâche naît
 * ou se ferme si et seulement si l'action qui la porte est validée. Le locataire est celui du contexte courant.
 */
public interface Tasks {

    /** Ouvre une tâche dont l'échéance suit le délai de son type ; journalisé ({@code task.created}). */
    UUID open(OpenTask task, Actor actor);

    /**
     * Termine les tâches encore ouvertes de cet objet et de ces types, avec l'issue donnée ({@code APPROVED},
     * {@code CHANGES_REQUESTED}…) ; journalisé ({@code task.completed}). Sans tâche ouverte, ne fait rien.
     */
    void closeFor(String subjectType, UUID subjectId, Set<TaskKind> kinds, String outcome, Actor actor);
}
