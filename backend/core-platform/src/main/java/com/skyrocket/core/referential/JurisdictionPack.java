package com.skyrocket.core.referential;

import com.skyrocket.kernel.money.CurrencyCode;
import com.skyrocket.kernel.money.RoundingRule;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Pack juridictionnel daté (§11) : identité d'une juridiction (régime, devise, arrondi des quittances, langues),
 * fiscalité (catégories fiscales, taxes et contributions), barèmes du coût de police et tarifs minimums de la
 * responsabilité civile automobile. Un pack publié ne change plus ; il s'applique à partir de
 * {@code effectiveFrom} jusqu'au pack suivant de la même juridiction. Forme JSON : fichiers de
 * {@code jurisdiction-packs/}, lus par {@code JurisdictionPackReader}.
 *
 * @param label libellés par langue ({@code fr} obligatoire)
 * @param remark remarque facultative (par exemple « valeurs fictives »), null si absente
 * @param invoiceRounding arrondi du total de chaque quittance, null si la juridiction n'en impose pas
 * @param nonPayment procédure de non-paiement (mise en demeure, suspension, résiliation), null si la juridiction
 *     n'en a pas encore : les échéances impayées ne sont alors que relancées
 * @param commissionCaps plafonds des taux de commission par catégorie fiscale (R8, §4.5 n°9) ; liste vide si la
 *     juridiction n'en impose pas, une catégorie absente n'étant pas plafonnée
 * @param claimDeclaration délai légal de déclaration des sinistres, en jours ouvrés, null si le pack n'en porte pas
 */
public record JurisdictionPack(
        String jurisdiction,
        String version,
        LocalDate effectiveFrom,
        Map<String, String> label,
        Map<String, String> remark,
        String legalRegime,
        CurrencyCode currency,
        RoundingRule invoiceRounding,
        List<String> languages,
        List<TaxCategory> taxCategories,
        List<Tax> taxes,
        List<FeeScale> policyFees,
        List<MotorLiabilityMinimum> motorLiabilityMinimums,
        NonPayment nonPayment,
        List<CommissionCap> commissionCaps,
        ClaimDeclaration claimDeclaration) {

    public JurisdictionPack {
        label = texts(label);
        remark = remark == null ? null : texts(remark);
        languages = List.copyOf(languages);
        taxCategories = List.copyOf(taxCategories);
        taxes = List.copyOf(taxes);
        policyFees = List.copyOf(policyFees);
        motorLiabilityMinimums = List.copyOf(motorLiabilityMinimums);
        commissionCaps = commissionCaps == null ? List.of() : List.copyOf(commissionCaps);
    }

    /** Désignation courte, par exemple {@code GN 2026.1}. */
    public String id() {
        return jurisdiction + " " + version;
    }

    /** Procédure de non-paiement de la juridiction, si le pack en porte une. */
    public Optional<NonPayment> nonPaymentProcedure() {
        return Optional.ofNullable(nonPayment);
    }

    /** Délai légal de déclaration des sinistres de la juridiction, si le pack en porte un. */
    public Optional<ClaimDeclaration> declarationDelays() {
        return Optional.ofNullable(claimDeclaration);
    }

    /** Taux de commission maximal, en pour cent de la prime nette, d'une catégorie fiscale, s'il existe. */
    public Optional<BigDecimal> commissionCap(String taxCategory) {
        return commissionCaps.stream()
                .filter(cap -> cap.categories().contains(taxCategory))
                .map(CommissionCap::maxPercent)
                .findFirst();
    }

    /** Barème du coût de police de la branche, s'il existe. */
    public Optional<FeeScale> policyFees(String lineOfBusiness) {
        return policyFees.stream().filter(scale -> scale.linesOfBusiness().contains(lineOfBusiness)).findFirst();
    }

    /** Tarif minimum de la responsabilité civile de la branche, s'il existe. */
    public Optional<MotorLiabilityMinimum> motorLiabilityMinimum(String lineOfBusiness) {
        return motorLiabilityMinimums.stream()
                .filter(minimum -> minimum.linesOfBusiness().contains(lineOfBusiness))
                .findFirst();
    }

    /** Vrai si la catégorie fiscale est connue du pack. */
    public boolean hasTaxCategory(String code) {
        return taxCategories.stream().anyMatch(category -> category.code().equals(code));
    }

    private static Map<String, String> texts(Map<String, String> texts) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(texts));
    }

    /**
     * Procédure de non-paiement d'une prime (art. 13 du Code CIMA, délais à valider par juridiction) : mise en demeure
     * {@code formalNoticeAfterDays} jours après l'échéance impayée, suspension de la garantie
     * {@code suspensionAfterDays} jours après la mise en demeure, résiliation {@code cancellationAfterDays} jours après
     * la suspension. Délais en jours, au moins 1.
     */
    public record NonPayment(int formalNoticeAfterDays, int suspensionAfterDays, int cancellationAfterDays) {}

    /**
     * Délai légal de déclaration d'un sinistre (art. 12 du Code CIMA : au moins cinq jours ouvrés, deux pour le vol) :
     * {@code workingDays} jours ouvrés après le jour du sinistre, {@code theftWorkingDays} pour un vol. De 1 à 60.
     */
    public record ClaimDeclaration(int workingDays, int theftWorkingDays) {}

    /**
     * Plafond réglementaire des commissions (R8, §4.5 n°9) : taux maximal, en pour cent de la prime nette, des
     * garanties des catégories fiscales citées.
     */
    public record CommissionCap(List<String> categories, BigDecimal maxPercent) {
        public CommissionCap {
            categories = List.copyOf(categories);
        }
    }

    /** Catégorie fiscale (par branche ou groupe de garanties). */
    public record TaxCategory(String code, Map<String, String> label) {
        public TaxCategory {
            label = texts(label);
        }
    }

    /**
     * Taxe ou contribution : taux dans [0, 1] appliqué aux primes nettes des garanties des catégories listées, et
     * au coût de police si {@code includeFees}.
     */
    public record Tax(String code, Map<String, String> label, BigDecimal rate, List<String> categories, boolean includeFees) {
        public Tax {
            label = texts(label);
            categories = List.copyOf(categories);
        }
    }

    /** Barème du coût de police des branches listées, par tranche de prime nette. */
    public record FeeScale(List<String> linesOfBusiness, List<FeeBand> bands) {
        public FeeScale {
            linesOfBusiness = List.copyOf(linesOfBusiness);
            bands = List.copyOf(bands);
        }

        /** Montant de la première tranche dont la borne couvre la prime nette (la dernière tranche est sans borne). */
        public BigDecimal fee(BigDecimal netPremium) {
            for (FeeBand band : bands) {
                if (band.upTo() == null || netPremium.compareTo(band.upTo()) <= 0) {
                    return band.amount();
                }
            }
            throw new IllegalStateException("Barème sans tranche finale : " + bands);
        }
    }

    /** Tranche d'un barème : jusqu'à {@code upTo} inclus (null : sans limite). */
    public record FeeBand(BigDecimal upTo, BigDecimal amount) {}

    /** Tarif minimum de la responsabilité civile des branches listées. */
    public record MotorLiabilityMinimum(List<String> linesOfBusiness, RateTable table) {
        public MotorLiabilityMinimum {
            linesOfBusiness = List.copyOf(linesOfBusiness);
        }
    }

    /**
     * Table de décision du pack, au format des tables de produit : ses entrées sont des codes de variables
     * tarifaires que le produit doit déclarer ; politique {@code UNIQUE} ou {@code FIRST}.
     */
    public record RateTable(
            String code,
            Map<String, String> label,
            String hitPolicy,
            List<String> inputs,
            List<RateTableRow> rows,
            BigDecimal defaultResult) {
        public RateTable {
            label = texts(label);
            inputs = List.copyOf(inputs);
            rows = List.copyOf(rows);
        }
    }

    /** Ligne d'une table du pack : une condition par entrée et un montant. */
    public record RateTableRow(List<String> when, BigDecimal result) {
        public RateTableRow {
            when = List.copyOf(when);
        }
    }
}
