package com.skyrocket.core.product.studio.checks;

import com.skyrocket.kernel.money.CurrencyCode;

/** Ce que les contrôles savent du produit en dehors de sa définition. */
public record ProductHeader(String code, String lineOfBusiness, String jurisdiction, CurrencyCode currency) {}
