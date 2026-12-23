/**
 * Corbeille de tâches (§8.2, ADR-0016) : tâches humaines rangées dans des files par rôle, attribuables à une
 * personne, avec une échéance et la séparation des tâches. Les autres modules ouvrent et ferment leurs tâches par
 * le port {@link com.skyrocket.core.task.Tasks}, dans leur propre transaction.
 */
@ApplicationModule(displayName = "Tâches")
package com.skyrocket.core.task;

import org.springframework.modulith.ApplicationModule;
