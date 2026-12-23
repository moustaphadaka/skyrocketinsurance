package com.skyrocket.core.task;

import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Délais des tâches par type, en heures calendaires ({@code skyrocket.tasks.due-hours}). Un type absent garde
 * le délai par défaut de {@link TaskKind}. Les heures ouvrées restent à trancher (§17.2 n°7).
 */
@ConfigurationProperties("skyrocket.tasks")
record TaskProperties(Map<TaskKind, Integer> dueHours) {

    TaskProperties {
        dueHours = dueHours == null ? Map.of() : Map.copyOf(dueHours);
    }

    int dueHours(TaskKind kind) {
        return dueHours.getOrDefault(kind, kind.defaultDueHours());
    }
}
