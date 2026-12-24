package com.skyrocket.core.product;

import java.math.BigDecimal;
import java.util.List;

/**
 * Offre de vente d'une version publiée : formules dans l'ordre de la définition, garanties incluses ou
 * optionnelles, variables tarifaires à saisir, et variables de durée et de fractionnement s'il y en a.
 */
public record Offer(
        String productCode,
        LocalizedText productName,
        String versionNumber,
        String jurisdiction,
        String currency,
        List<OfferPlan> plans,
        List<OfferVariable> variables,
        String termVariable,
        String instalmentVariable) {

    public Offer {
        plans = List.copyOf(plans);
        variables = List.copyOf(variables);
    }

    /** Formule et ses garanties. */
    public record OfferPlan(String code, LocalizedText name, List<OfferCoverage> coverages) {

        public OfferPlan {
            coverages = List.copyOf(coverages);
        }
    }

    /** Garantie d'une formule : incluse, ou optionnelle (à demander) ; obligation légale. */
    public record OfferCoverage(String code, LocalizedText name, boolean included, boolean mandatoryByLaw) {}

    /**
     * Variable tarifaire : type (NUMBER, TEXT, BOOLEAN), valeurs admises, bornes ; {@code adjustment} quand une étape
     * {@code ADJUSTMENT} la lit (remise ou majoration en pourcentage, ADR-0027).
     */
    public record OfferVariable(
            String code,
            LocalizedText label,
            String type,
            List<String> values,
            BigDecimal minimum,
            BigDecimal maximum,
            boolean adjustment) {

        public OfferVariable {
            values = List.copyOf(values);
        }

        /** Variable qui n'est lue par aucune étape d'ajustement. */
        public OfferVariable(
                String code, LocalizedText label, String type, List<String> values, BigDecimal minimum, BigDecimal maximum) {
            this(code, label, type, values, minimum, maximum, false);
        }
    }
}
