package com.skyrocket.core.product.studio.definition;

/** Garantie d'une formule, désignée par son code. */
public record PlanCoverage(String coverageCode, Inclusion inclusion) {}
