package com.skyrocket.core.task;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/** Tâche lue de la corbeille. Le retard se calcule à la lecture, à partir de l'échéance. */
record Task(
        UUID id,
        TaskKind kind,
        LocalizedMessage title,
        String description,
        String subjectType,
        UUID subjectId,
        String subjectLabel,
        String link,
        String queue,
        String assignee,
        Set<String> excludedSubjects,
        Set<String> excludedUsernames,
        TaskStatus status,
        String outcome,
        String comment,
        Instant createdAt,
        String createdBy,
        Instant dueAt,
        Instant completedAt,
        String completedBy,
        long version) {

    /** En retard : encore ouverte, échéance passée. */
    boolean overdue(Instant now) {
        return status == TaskStatus.OPEN && dueAt.isBefore(now);
    }

    /** Vrai si la séparation des tâches écarte cette personne. */
    boolean excludes(Actor actor) {
        return excludedSubjects.contains(actor.subject()) || excludedUsernames.contains(actor.username());
    }

    /** Libellé du journal d'audit. */
    String label() {
        return title.fr();
    }
}
