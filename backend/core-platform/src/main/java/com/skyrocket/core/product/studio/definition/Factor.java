package com.skyrocket.core.product.studio.definition;

import java.math.BigDecimal;

/** Coefficient conditionnel : {@code premium} est multipliée par {@code factor} quand {@code when} est vraie. */
public record Factor(String code, String when, BigDecimal factor) {}
