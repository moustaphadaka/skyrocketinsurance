package com.skyrocket.core.referential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.skyrocket.core.referential.internal.JurisdictionPackReader;
import com.skyrocket.kernel.money.CurrencyCode;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class JurisdictionPackReaderTest {

    static final JsonMapper JSON = JsonMapper.builder().build();

    static ObjectNode resource(String path) {
        try (InputStream in = JurisdictionPackReaderTest.class.getResourceAsStream(path)) {
            return (ObjectNode) JSON.readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Pack de développement (valeurs fictives), base des cas d'erreur. */
    static ObjectNode developmentPack() {
        return resource("/jurisdiction-packs-dev/GN/2026.1.json");
    }

    static String failure(Consumer<ObjectNode> change) {
        ObjectNode json = developmentPack();
        change.accept(json);
        IllegalStateException error = catchThrowableOfType(
                IllegalStateException.class, () -> JurisdictionPackReader.read("GN/2026.1.json", json));
        assertThat(error).as("le pack modifié doit être refusé").isNotNull();
        return error.getMessage();
    }

    @Test
    void le_pack_de_developpement_se_lit() {
        JurisdictionPack pack = JurisdictionPackReader.read("dev", developmentPack());

        assertThat(pack.id()).isEqualTo("GN 2026.1");
        assertThat(pack.effectiveFrom()).isEqualTo(LocalDate.of(2026, 1, 1));
        assertThat(pack.label()).containsEntry("fr", "Pack Guinée — développement");
        assertThat(pack.legalRegime()).isEqualTo("GN_CODE_ASSURANCES_2016");
        assertThat(pack.currency()).isEqualTo(CurrencyCode.GNF);
        assertThat(pack.invoiceRounding().increment()).isEqualByComparingTo("100");
        assertThat(pack.invoiceRounding().mode()).isEqualTo(RoundingMode.HALF_UP);
        assertThat(pack.languages()).containsExactly("fr", "en");
        assertThat(pack.taxes()).extracting(JurisdictionPack.Tax::code)
                .containsExactly("TAXE_CONTRATS", "CONTRIBUTION_FGA");
        assertThat(pack.taxes().get(1).rate()).isEqualByComparingTo("0.025");
        assertThat(pack.taxes().get(0).includeFees()).isTrue();
        assertThat(pack.taxes().get(1).includeFees()).isFalse();
        assertThat(pack.hasTaxCategory("AUTO_RC")).isTrue();
        assertThat(pack.hasTaxCategory("TSCA_RC")).isFalse();
        assertThat(pack.policyFees("HABITATION")).isPresent();
        JurisdictionPack.FeeScale motor = pack.policyFees("AUTOMOBILE").orElseThrow();
        assertThat(motor.fee(new BigDecimal("100000"))).isEqualByComparingTo("3000");
        assertThat(motor.fee(new BigDecimal("100001"))).isEqualByComparingTo("5000");
        assertThat(motor.fee(new BigDecimal("600000"))).isEqualByComparingTo("10000");
        assertThat(pack.policyFees("TRANSPORT")).isEmpty();
        JurisdictionPack.RateTable table = pack.motorLiabilityMinimum("AUTOMOBILE").orElseThrow().table();
        assertThat(table.code()).isEqualTo("RC_MIN_AUTO");
        assertThat(table.hitPolicy()).isEqualTo("FIRST");
        assertThat(table.inputs()).containsExactly("puissanceFiscale");
        assertThat(table.rows()).extracting(JurisdictionPack.RateTableRow::result)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("40000"), new BigDecimal("60000"), new BigDecimal("90000"));
        assertThat(table.defaultResult()).isNull();
        assertThat(pack.motorLiabilityMinimum("HABITATION")).isEmpty();
    }

    @Test
    void le_pack_de_production_se_lit_avec_des_listes_vides() {
        JurisdictionPack pack = JurisdictionPackReader.read("prod", resource("/jurisdiction-packs/GN/2026.1.json"));

        assertThat(pack.id()).isEqualTo("GN 2026.1");
        assertThat(pack.remark()).containsKey("fr");
        assertThat(pack.taxCategories()).isEmpty();
        assertThat(pack.taxes()).isEmpty();
        assertThat(pack.policyFees()).isEmpty();
        assertThat(pack.motorLiabilityMinimums()).isEmpty();
    }

    @Test
    void un_pack_sans_arrondi_ni_remarque_se_lit() {
        ObjectNode json = developmentPack();
        json.remove("invoiceRounding");
        json.remove("remark");

        JurisdictionPack pack = JurisdictionPackReader.read("dev", json);

        assertThat(pack.invoiceRounding()).isNull();
        assertThat(pack.remark()).isNull();
    }

    @Test
    void un_taux_superieur_a_un_est_refuse() {
        assertThat(failure(json -> ((ObjectNode) json.get("taxes").get(0)).put("rate", "1.5")))
                .contains("GN/2026.1.json")
                .contains("/taxes/0/rate");
    }

    @Test
    void une_taxe_sur_une_categorie_inconnue_est_refusee() {
        assertThat(failure(json -> ((ArrayNode) json.get("taxes").get(0).get("categories")).set(0, "TSCA_RC")))
                .contains("/taxes/0/categories/0")
                .contains("TSCA_RC");
    }

    @Test
    void des_tranches_non_croissantes_sont_refusees() {
        assertThat(failure(json -> {
            ArrayNode bands = (ArrayNode) json.get("policyFees").get(0).get("bands");
            ((ObjectNode) bands.get(0)).put("upTo", "500000");
            ((ObjectNode) bands.get(1)).put("upTo", "100000");
        })).contains("/policyFees/0/bands/1/upTo");
    }

    @Test
    void une_derniere_tranche_bornee_est_refusee() {
        assertThat(failure(json -> ((ObjectNode) json.get("policyFees").get(0).get("bands").get(2))
                        .put("upTo", "900000")))
                .contains("/policyFees/0/bands/2");
    }

    @Test
    void la_politique_sum_est_refusee_pour_le_tarif_minimum() {
        assertThat(failure(json -> ((ObjectNode) json.get("motorLiabilityMinimums").get(0).get("table"))
                        .put("hitPolicy", "SUM")))
                .contains("/motorLiabilityMinimums/0/table/hitPolicy");
    }

    @Test
    void une_ligne_qui_n_a_pas_une_cellule_par_entree_est_refusee() {
        assertThat(failure(json -> ((ArrayNode) json.get("motorLiabilityMinimums").get(0).get("table")
                                .get("rows").get(0).get("when"))
                        .add("ESSENCE")))
                .contains("/motorLiabilityMinimums/0/table/rows/0/when");
    }

    @Test
    void le_pack_de_developpement_porte_la_procedure_de_non_paiement() {
        JurisdictionPack pack = JurisdictionPackReader.read("dev", developmentPack());

        assertThat(pack.nonPaymentProcedure()).hasValue(new JurisdictionPack.NonPayment(10, 30, 10));
    }

    @Test
    void un_pack_sans_procedure_reste_valide() {
        ObjectNode json = developmentPack();
        json.remove("nonPayment");

        assertThat(JurisdictionPackReader.read("dev", json).nonPaymentProcedure()).isEmpty();
        assertThat(TestPacks.production().nonPaymentProcedure()).isEmpty();
    }

    @Test
    void le_pack_de_developpement_porte_le_delai_de_declaration_des_sinistres() {
        JurisdictionPack pack = JurisdictionPackReader.read("dev", developmentPack());

        assertThat(pack.declarationDelays()).hasValue(new JurisdictionPack.ClaimDeclaration(5, 2));
    }

    @Test
    void un_pack_sans_delai_de_declaration_reste_valide() {
        ObjectNode json = developmentPack();
        json.remove("claimDeclaration");

        assertThat(JurisdictionPackReader.read("dev", json).declarationDelays()).isEmpty();
        assertThat(TestPacks.production().declarationDelays()).isEmpty();
    }

    @Test
    void un_delai_de_declaration_hors_bornes_est_refuse() {
        assertThat(failure(json -> ((ObjectNode) json.get("claimDeclaration")).put("workingDays", 0)))
                .contains("/claimDeclaration/workingDays");
        assertThat(failure(json -> ((ObjectNode) json.get("claimDeclaration")).put("theftWorkingDays", 61)))
                .contains("/claimDeclaration/theftWorkingDays");
        assertThat(failure(json -> ((ObjectNode) json.get("claimDeclaration")).remove("theftWorkingDays")))
                .contains("/claimDeclaration/theftWorkingDays");
        assertThat(failure(json -> ((ObjectNode) json.get("claimDeclaration")).put("workingDays", "5")))
                .contains("/claimDeclaration/workingDays");
        assertThat(failure(json -> ((ObjectNode) json.get("claimDeclaration")).put("calendarDays", 5)))
                .contains("/claimDeclaration/calendarDays");
    }

    @Test
    void un_delai_nul_ou_negatif_est_refuse() {
        assertThat(failure(json -> ((ObjectNode) json.get("nonPayment")).put("suspensionAfterDays", 0)))
                .contains("/nonPayment/suspensionAfterDays");
        assertThat(failure(json -> ((ObjectNode) json.get("nonPayment")).put("cancellationAfterDays", -3)))
                .contains("/nonPayment/cancellationAfterDays");
        assertThat(failure(json -> ((ObjectNode) json.get("nonPayment")).put("formalNoticeAfterDays", "10")))
                .contains("/nonPayment/formalNoticeAfterDays");
        assertThat(failure(json -> ((ObjectNode) json.get("nonPayment")).remove("formalNoticeAfterDays")))
                .contains("/nonPayment/formalNoticeAfterDays");
        assertThat(failure(json -> ((ObjectNode) json.get("nonPayment")).put("graceDays", 5)))
                .contains("/nonPayment/graceDays");
    }

    @Test
    void un_champ_inconnu_est_refuse() {
        assertThat(failure(json -> json.put("taxe", "0.1"))).contains("/taxe");
    }

    @Test
    void un_montant_avec_des_decimales_en_gnf_est_refuse() {
        assertThat(failure(json -> ((ObjectNode) json.get("policyFees").get(1).get("bands").get(0))
                        .put("amount", "12.5")))
                .contains("/policyFees/1/bands/0/amount");
    }

    @Test
    void une_branche_dans_deux_baremes_est_refusee() {
        assertThat(failure(json -> ((ArrayNode) json.get("policyFees").get(1).get("linesOfBusiness"))
                        .add("AUTOMOBILE")))
                .contains("/policyFees/1/linesOfBusiness/1");
    }

    static ObjectNode cap(String maxPercent, String... categories) {
        ObjectNode cap = JSON.createObjectNode();
        ArrayNode list = cap.putArray("categories");
        for (String category : categories) {
            list.add(category);
        }
        cap.put("maxPercent", maxPercent);
        return cap;
    }

    static void caps(ObjectNode json, ObjectNode... caps) {
        ArrayNode list = json.putArray("commissionCaps");
        for (ObjectNode cap : caps) {
            list.add(cap);
        }
    }

    @Test
    void lit_les_plafonds_de_commission() {
        ObjectNode json = developmentPack();
        caps(json, cap("10", "AUTO_RC"));

        JurisdictionPack pack = JurisdictionPackReader.read("dev", json);

        assertThat(pack.commissionCaps()).containsExactly(
                new JurisdictionPack.CommissionCap(List.of("AUTO_RC"), new BigDecimal("10")));
        assertThat(pack.commissionCap("AUTO_RC")).hasValue(new BigDecimal("10"));
        assertThat(pack.commissionCap("MRH")).isEmpty();
    }

    @Test
    void le_pack_de_developpement_porte_des_plafonds_fictifs() {
        JurisdictionPack pack = JurisdictionPackReader.read("dev", developmentPack());

        assertThat(pack.commissionCap("AUTO_RC")).hasValue(new BigDecimal("10"));
        assertThat(pack.commissionCap("AUTO_DOMMAGES")).hasValue(new BigDecimal("20"));
        assertThat(pack.commissionCap("MRH")).hasValue(new BigDecimal("25"));
    }

    @Test
    void pack_sans_plafond_accepte() {
        ObjectNode json = developmentPack();
        json.remove("commissionCaps");

        JurisdictionPack pack = JurisdictionPackReader.read("dev", json);

        assertThat(pack.commissionCaps()).isEmpty();
        assertThat(pack.commissionCap("AUTO_RC")).isEmpty();
        assertThat(TestPacks.production().commissionCaps()).isEmpty();
    }

    @Test
    void plafond_d_une_categorie_inconnue_refuse() {
        assertThat(failure(json -> caps(json, cap("10", "AUTO_RC", "VIE"))))
                .contains("/commissionCaps/0/categories/1");
    }

    @Test
    void categorie_dans_deux_plafonds_refusee() {
        assertThat(failure(json -> caps(json, cap("10", "AUTO_RC"), cap("20", "MRH", "AUTO_RC"))))
                .contains("/commissionCaps/1/categories/1");
    }

    @Test
    void plafond_hors_de_0_a_100_refuse() {
        assertThat(failure(json -> caps(json, cap("120", "AUTO_RC")))).contains("/commissionCaps/0/maxPercent");
        assertThat(failure(json -> caps(json, cap("-1", "AUTO_RC")))).contains("/commissionCaps/0/maxPercent");
    }

    @Test
    void plafond_non_decimal_refuse() {
        assertThat(failure(json -> {
            ObjectNode cap = cap("10", "AUTO_RC");
            cap.put("maxPercent", 10);
            caps(json, cap);
        })).contains("/commissionCaps/0/maxPercent");
        assertThat(failure(json -> {
            ObjectNode cap = cap("10", "AUTO_RC");
            cap.put("ceiling", "10");
            caps(json, cap);
        })).contains("/commissionCaps/0/ceiling");
    }

    @Test
    void les_champs_obligatoires_manquants_sont_tous_signales() {
        String message = failure(json -> {
            json.remove("version");
            json.remove("currency");
            ((ObjectNode) json.get("label")).remove("fr");
        });
        assertThat(message).contains("/version").contains("/currency").contains("/label/fr");
    }
}
