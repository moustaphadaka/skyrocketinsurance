package com.skyrocket.core.product.studio.checks;

import static com.skyrocket.core.product.studio.Fixtures.autoParticulier;
import static com.skyrocket.core.product.studio.Fixtures.coverage;
import static com.skyrocket.core.product.studio.Fixtures.withCommissions;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.product.studio.definition.CommissionChannel;
import com.skyrocket.core.product.studio.definition.CommissionRate;
import com.skyrocket.core.product.studio.definition.Coverage;
import com.skyrocket.core.product.studio.definition.DefinitionReader;
import com.skyrocket.core.product.studio.definition.ProductDefinition;
import com.skyrocket.core.referential.JurisdictionPack;
import com.skyrocket.core.referential.TestPacks;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class CommissionChecksTest {

    /** Pack GN 2999.1 : AUTO_RC plafonnée à 10 %, AUTO_DOMMAGES à 20 %, MRH sans plafond. */
    static final JurisdictionPack CAPPED = TestPacks.guineaFuture();

    static List<Finding> check(ObjectNode json, JurisdictionPack pack) {
        return CommissionChecks.check(DefinitionReader.read(json), pack);
    }

    static List<String> pointers(List<Finding> findings) {
        return findings.stream().map(Finding::pointer).toList();
    }

    static void rates(ObjectNode json, int coverage, String... channelAndPercent) {
        ArrayNode rates = coverage(json, coverage).putArray("commissions");
        for (int i = 0; i < channelAndPercent.length; i += 2) {
            rates.addObject().put("channel", channelAndPercent[i]).put("percent", channelAndPercent[i + 1]);
        }
    }

    /** Définition dont la garantie {@code index} porte un seul taux, tel quel (sans passer par la lecture). */
    static ProductDefinition withRate(int index, CommissionChannel channel, String percent) {
        ProductDefinition definition = DefinitionReader.read(autoParticulier());
        List<Coverage> coverages = new ArrayList<>(definition.coverages());
        Coverage c = coverages.get(index);
        coverages.set(index, new Coverage(c.code(), c.name(), c.nature(), c.mandatoryByLaw(), c.taxCategory(),
                c.regulatoryCode(), c.limits(), c.deductibles(),
                List.of(new CommissionRate(channel, new BigDecimal(percent)))));
        return new ProductDefinition(definition.name(), definition.description(), coverages, definition.plans(),
                definition.pricing(), definition.questionnaire());
    }

    @Test
    void sans_bareme_le_controle_passe() {
        assertThat(check(autoParticulier(), CAPPED)).isEmpty();
    }

    @Test
    void un_taux_au_plafond_passe() {
        ObjectNode json = autoParticulier();
        rates(json, 0, "GENERAL_AGENT", "8", "BROKER", "10");
        rates(json, 4, "BROKER", "20");

        assertThat(check(json, CAPPED)).isEmpty();
    }

    @Test
    void un_taux_au_dessus_du_plafond_du_pack_echoue() {
        List<Finding> findings = check(withCommissions(autoParticulier()), CAPPED);

        assertThat(pointers(findings)).containsExactly("/coverages/0/commissions/1/percent");
        assertThat(findings.getFirst().message().in("fr")).isEqualTo(
                "Le taux de commission de 12 % (BROKER) de la garantie RC dépasse le plafond de 10 % du pack "
                        + "GN 2999.1 pour la catégorie AUTO_RC.");
        assertThat(findings.getFirst().message().in("en")).isEqualTo(
                "The 12% commission rate (BROKER) of coverage RC exceeds the 10% cap of pack GN 2999.1 for "
                        + "category AUTO_RC.");
    }

    @Test
    void sans_plafond_pour_la_categorie_le_taux_passe() {
        ObjectNode json = autoParticulier();
        coverage(json, 1).put("taxCategory", "MRH");
        rates(json, 1, "BROKER", "30");

        assertThat(check(json, CAPPED)).isEmpty();
        assertThat(check(withCommissions(autoParticulier()), TestPacks.guinea())).isEmpty();
    }

    @Test
    void un_canal_en_double_echoue() {
        ObjectNode json = autoParticulier();
        rates(json, 0, "BROKER", "10", "BROKER", "8");

        assertThat(pointers(check(json, CAPPED))).containsExactly("/coverages/0/commissions/1/channel");
    }

    @Test
    void un_taux_hors_de_0_a_100_echoue() {
        ObjectNode json = autoParticulier();
        rates(json, 1, "BROKER", "120");

        assertThat(pointers(check(json, CAPPED))).containsExactly("/coverages/1/commissions/0/percent");
        assertThat(pointers(CommissionChecks.check(withRate(1, CommissionChannel.BROKER, "-1"), CAPPED)))
                .containsExactly("/coverages/1/commissions/0/percent");
    }

    @Test
    void sans_pack_le_controle_ne_juge_que_les_bornes() {
        assertThat(check(withCommissions(autoParticulier()), null)).isEmpty();
        ObjectNode json = autoParticulier();
        rates(json, 0, "BROKER", "120");

        assertThat(pointers(check(json, null))).containsExactly("/coverages/0/commissions/0/percent");
    }
}
