package com.skyrocket.core.product.studio;

import com.skyrocket.core.product.LocalizedText;
import com.skyrocket.core.product.studio.definition.Deductible;
import com.skyrocket.core.product.studio.definition.Limit;
import com.skyrocket.core.product.studio.definition.LimitBasis;
import com.skyrocket.kernel.money.Money;
import java.math.BigDecimal;

/** Mise en forme des plafonds et des franchises d'une garantie, en français et en anglais. */
final class CoverageTermFormats {

    private CoverageTermFormats() {}

    /** « 1 000 000 GNF par sinistre », « 100 % de la valeur assurée par sinistre », « illimité par sinistre ». */
    static LocalizedText limit(Limit limit) {
        String fr = switch (limit.type()) {
            case FIXED -> money(limit.amount(), false);
            case PERCENT_OF_SUM_INSURED -> percent(limit.percentage(), false) + " de la valeur assurée";
            case UNLIMITED -> "illimité";
        };
        String en = switch (limit.type()) {
            case FIXED -> money(limit.amount(), true);
            case PERCENT_OF_SUM_INSURED -> percent(limit.percentage(), true) + " of the sum insured";
            case UNLIMITED -> "unlimited";
        };
        return new LocalizedText(fr + " " + basis(limit.basis(), false), en + " " + basis(limit.basis(), true));
    }

    /** « 50 000 GNF », « 10 % du sinistre, minimum 250 000 GNF, maximum 1 000 000 GNF ». */
    static LocalizedText deductible(Deductible deductible) {
        StringBuilder fr = new StringBuilder();
        StringBuilder en = new StringBuilder();
        switch (deductible.type()) {
            case FIXED -> {
                fr.append(money(deductible.amount(), false));
                en.append(money(deductible.amount(), true));
            }
            case PERCENT_OF_CLAIM -> {
                fr.append(percent(deductible.percentage(), false)).append(" du sinistre");
                en.append(percent(deductible.percentage(), true)).append(" of the claim");
            }
        }
        if (deductible.minimum() != null) {
            fr.append(", minimum ").append(money(deductible.minimum(), false));
            en.append(", minimum ").append(money(deductible.minimum(), true));
        }
        if (deductible.maximum() != null) {
            fr.append(", maximum ").append(money(deductible.maximum(), false));
            en.append(", maximum ").append(money(deductible.maximum(), true));
        }
        return new LocalizedText(fr.toString(), en.toString());
    }

    private static String basis(LimitBasis basis, boolean english) {
        return switch (basis) {
            case PER_CLAIM -> english ? "per claim" : "par sinistre";
            case PER_YEAR -> english ? "per policy year" : "par année d'assurance";
            case PER_EVENT -> english ? "per event" : "par événement";
            case PER_VICTIM -> english ? "per victim" : "par victime";
        };
    }

    private static String percent(BigDecimal value, boolean english) {
        String plain = value.stripTrailingZeros().toPlainString();
        return english ? plain + "%" : plain.replace('.', ',') + " %";
    }

    private static String money(Money money, boolean english) {
        String plain = money.amount().stripTrailingZeros().toPlainString();
        int dot = plain.indexOf('.');
        String whole = dot < 0 ? plain : plain.substring(0, dot);
        String fraction = dot < 0 ? "" : plain.substring(dot + 1);
        StringBuilder grouped = new StringBuilder();
        for (int i = 0; i < whole.length(); i++) {
            if (i > 0 && (whole.length() - i) % 3 == 0) {
                grouped.append(english ? ',' : ' ');
            }
            grouped.append(whole.charAt(i));
        }
        if (!fraction.isEmpty()) {
            grouped.append(english ? '.' : ',').append(fraction);
        }
        return grouped + " " + money.currency().name();
    }
}
