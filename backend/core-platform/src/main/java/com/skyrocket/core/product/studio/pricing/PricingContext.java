package com.skyrocket.core.product.studio.pricing;

import com.skyrocket.core.referential.JurisdictionPack;
import com.skyrocket.kernel.money.CurrencyCode;
import java.time.LocalDate;

/**
 * Contexte d'un calcul de prime : devise, branche et juridiction du produit, date de référence et pack
 * juridictionnel en vigueur à cette date ({@code pack} null si aucun).
 */
public record PricingContext(
        CurrencyCode currency, String lineOfBusiness, String jurisdiction, LocalDate date, JurisdictionPack pack) {}
