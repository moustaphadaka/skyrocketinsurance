package com.skyrocket.core.product.studio.checks;

import com.skyrocket.core.product.studio.definition.CommissionChannel;
import com.skyrocket.core.product.studio.definition.CommissionRate;
import com.skyrocket.core.product.studio.definition.Coverage;
import com.skyrocket.core.product.studio.definition.ProductDefinition;
import com.skyrocket.core.referential.JurisdictionPack;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Contrôle {@code COMMISSIONS} (§4.5 n°9) : chaque garantie a au plus un taux par canal, chaque taux est compris
 * entre 0 et 100 % et ne dépasse pas le plafond de la catégorie fiscale de sa garantie dans le pack juridictionnel
 * en vigueur à la date de référence (R8). Sans pack, seules les bornes sont jugées.
 */
final class CommissionChecks {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private CommissionChecks() {}

    static List<Finding> check(ProductDefinition definition, JurisdictionPack pack) {
        List<Finding> findings = new ArrayList<>();
        for (int i = 0; i < definition.coverages().size(); i++) {
            Coverage coverage = definition.coverages().get(i);
            Set<CommissionChannel> seen = EnumSet.noneOf(CommissionChannel.class);
            Optional<BigDecimal> cap = pack == null || coverage.taxCategory() == null
                    ? Optional.empty()
                    : pack.commissionCap(coverage.taxCategory());
            for (int j = 0; j < coverage.commissions().size(); j++) {
                CommissionRate rate = coverage.commissions().get(j);
                String at = "/coverages/" + i + "/commissions/" + j;
                String percent = rate.percent().stripTrailingZeros().toPlainString();
                if (!seen.add(rate.channel())) {
                    findings.add(finding(at + "/channel",
                            "Le canal " + rate.channel() + " figure deux fois au barème de la garantie "
                                    + coverage.code() + ".",
                            "Channel " + rate.channel() + " appears twice in the commission schedule of coverage "
                                    + coverage.code() + "."));
                } else if (rate.percent().signum() < 0 || rate.percent().compareTo(HUNDRED) > 0) {
                    findings.add(finding(at + "/percent",
                            "Le taux de commission de " + percent + " % (" + rate.channel() + ") de la garantie "
                                    + coverage.code() + " doit être compris entre 0 et 100 %.",
                            "The " + percent + "% commission rate (" + rate.channel() + ") of coverage "
                                    + coverage.code() + " must be between 0 and 100%."));
                } else if (cap.isPresent() && rate.percent().compareTo(cap.get()) > 0) {
                    String max = cap.get().stripTrailingZeros().toPlainString();
                    findings.add(finding(at + "/percent",
                            "Le taux de commission de " + percent + " % (" + rate.channel() + ") de la garantie "
                                    + coverage.code() + " dépasse le plafond de " + max + " % du pack " + pack.id()
                                    + " pour la catégorie " + coverage.taxCategory() + ".",
                            "The " + percent + "% commission rate (" + rate.channel() + ") of coverage "
                                    + coverage.code() + " exceeds the " + max + "% cap of pack " + pack.id()
                                    + " for category " + coverage.taxCategory() + "."));
                }
            }
        }
        return findings;
    }

    private static Finding finding(String pointer, String fr, String en) {
        return new Finding(pointer, LocalizedMessage.of(fr, en));
    }
}
