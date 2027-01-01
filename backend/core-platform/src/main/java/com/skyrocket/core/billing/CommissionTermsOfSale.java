package com.skyrocket.core.billing;

import com.skyrocket.core.product.SalePrice;
import java.time.LocalDate;

/**
 * Conditions d'une vente pour le calcul des commissions : la version du produit (son barème), le prix figé (primes par
 * garantie, pack appliqué) et la date de l'acte, à laquelle se lit la règle d'acquisition de l'intermédiaire.
 */
public record CommissionTermsOfSale(String productCode, String productVersion, SalePrice price, LocalDate on) {}
