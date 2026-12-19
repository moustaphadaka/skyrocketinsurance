package com.skyrocket.core.product.studio.checks;

import com.skyrocket.kernel.error.LocalizedMessage;

/** Constat d'un contrôle : emplacement dans la définition (pointeur JSON) et explication bilingue. */
public record Finding(String pointer, LocalizedMessage message) {}
