package com.skyrocket.core.quote;

import com.skyrocket.core.product.LocalizedText;
import com.skyrocket.core.product.SalePrice;
import com.skyrocket.kernel.error.LocalizedMessage;

/** Prix d'une formule avec la saisie du devis, ou la raison pour laquelle elle ne se tarifie pas. */
public record PlanComparison(String plan, LocalizedText name, SalePrice price, LocalizedMessage error) {}
