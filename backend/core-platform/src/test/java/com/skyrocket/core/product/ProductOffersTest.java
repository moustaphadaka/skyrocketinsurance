package com.skyrocket.core.product;

import static com.skyrocket.core.product.studio.PublishedProducts.AUTO;
import static com.skyrocket.core.product.studio.PublishedProducts.AUTO_VERSION;
import static com.skyrocket.core.common.tenancy.TenantContext.callAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.skyrocket.core.product.studio.Fixtures;
import com.skyrocket.core.product.studio.PublishedProducts;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** Offre de vente d'une version publiée (§5.1 étape 5) : formules, garanties, variables, tarification datée. */
class ProductOffersTest extends IntegrationTest {

    static final JsonNodeFactory NODES = JsonNodeFactory.instance;
    static final LocalDate EFFECT = LocalDate.of(2027, 1, 15);

    @Autowired
    ProductOffers offers;

    UUID tenant;

    @BeforeEach
    void publishedAuto() {
        tenant = PublishedProducts.newTenant();
        PublishedProducts.auto(tenant);
    }

    static Map<String, JsonNode> tiersConakry() {
        return Map.of(
                "puissanceFiscale", NODES.numberNode(7),
                "energie", NODES.stringNode("ESSENCE"),
                "zone", NODES.stringNode("CONAKRY"),
                "valeurVenale", NODES.numberNode(5000000),
                "antivol", NODES.booleanNode(false));
    }

    @Test
    void l_offre_d_une_version_publiee_liste_formules_garanties_et_variables() {
        Offer offer = callAs(tenant, () -> offers.offer(AUTO, AUTO_VERSION));

        assertThat(offer.productCode()).isEqualTo(AUTO);
        assertThat(offer.productName().in("fr")).isEqualTo("Auto Particulier Guinée");
        assertThat(offer.versionNumber()).isEqualTo(AUTO_VERSION);
        assertThat(offer.jurisdiction()).isEqualTo("GN");
        assertThat(offer.currency()).isEqualTo("GNF");
        assertThat(offer.plans()).extracting(Offer.OfferPlan::code).containsExactly("TIERS", "TIERS_PLUS", "TOUS_RISQUES");
        Offer.OfferPlan tiersPlus = offer.plans().get(1);
        assertThat(tiersPlus.name().in("fr")).isEqualTo("Tiers Plus");
        assertThat(tiersPlus.coverages())
                .extracting(Offer.OfferCoverage::code, Offer.OfferCoverage::included, Offer.OfferCoverage::mandatoryByLaw)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("RC", true, true),
                        org.assertj.core.groups.Tuple.tuple("DEFENSE_RECOURS", true, false),
                        org.assertj.core.groups.Tuple.tuple("BRIS_GLACES", true, false),
                        org.assertj.core.groups.Tuple.tuple("VOL", false, false));
        assertThat(tiersPlus.coverages().get(3).name().in("fr")).isEqualTo("Vol");
        assertThat(offer.variables()).extracting(Offer.OfferVariable::code)
                .containsExactly("puissanceFiscale", "energie", "zone", "valeurVenale", "antivol");
        Offer.OfferVariable power = offer.variables().get(0);
        assertThat(power.type()).isEqualTo("NUMBER");
        assertThat(power.minimum()).isEqualByComparingTo("1");
        assertThat(power.maximum()).isEqualByComparingTo("50");
        assertThat(offer.variables().get(1).values()).containsExactly("ESSENCE", "DIESEL");
        assertThat(offer.variables().get(4).type()).isEqualTo("BOOLEAN");
        assertThat(offer.termVariable()).isNull();
        assertThat(offer.instalmentVariable()).isNull();
    }

    @Test
    void l_offre_porte_l_empreinte_de_la_version() {
        Offer offer = callAs(tenant, () -> offers.offer(AUTO, AUTO_VERSION));

        assertThat(offer.fingerprint()).matches("[0-9a-f]{64}");
        assertThat(callAs(tenant, () -> offers.offer(AUTO, AUTO_VERSION)).fingerprint()).isEqualTo(offer.fingerprint());
    }

    @Test
    void tarifer_une_version_publiee_rend_la_quittance_du_pack_a_la_date_d_effet() {
        SalePrice price = callAs(tenant, () -> offers.price(AUTO, AUTO_VERSION,
                new SaleRequest("TIERS", List.of(), tiersConakry(), EFFECT)));

        assertThat(price.currency()).isEqualTo("GNF");
        assertThat(price.plan()).isEqualTo("TIERS");
        assertThat(price.coverages()).extracting(SalePrice.SaleCoverage::code).containsExactly("RC", "DEFENSE_RECOURS");
        assertThat(price.coverages().get(0).premium()).isEqualByComparingTo("120000");
        assertThat(price.netPremium()).isEqualByComparingTo("135000");
        assertThat(price.pack().version()).isEqualTo("2000.1");
        assertThat(price.invoice().total()).isEqualByComparingTo("157000");
        assertThat(price.invoice().taxes()).isNotEmpty();
        assertThat(price.termMonths()).isEqualTo(12);
        assertThat(price.schedule()).hasSize(1);
        assertThat(price.schedule().get(0).dueDate()).isEqualTo(EFFECT);
        assertThat(price.schedule().get(0).amount()).isEqualByComparingTo(new BigDecimal("157000"));
    }

    @Test
    void la_vente_rend_les_regles_declenchees() {
        UUID other = PublishedProducts.newTenant();
        PublishedProducts.auto(other, "PUBLISHED", Fixtures.withRules(Fixtures.autoParticulierWithPricing()));
        Map<String, JsonNode> inputs = new HashMap<>(tiersConakry());
        inputs.put("valeurVenale", NODES.numberNode(200000000));

        SalePrice price = callAs(other, () -> offers.price(AUTO, AUTO_VERSION,
                new SaleRequest("TIERS", List.of(), inputs, EFFECT)));

        assertThat(price.rules())
                .extracting(SalePrice.SaleRule::code, SalePrice.SaleRule::effect, SalePrice.SaleRule::level)
                .containsExactly(tuple("VALEUR_ELEVEE", "REFERRAL", 2), tuple("SANS_ANTIVOL", "WARNING", null));
        assertThat(price.rules().getFirst().message().fr()).startsWith("Valeur vénale supérieure");
        assertThat(callAs(tenant, () -> offers.price(AUTO, AUTO_VERSION,
                new SaleRequest("TIERS", List.of(), tiersConakry(), EFFECT))).rules()).isEmpty();
    }

    @Test
    void l_offre_designe_les_variables_de_remise() {
        UUID other = PublishedProducts.newTenant();
        PublishedProducts.auto(other, "PUBLISHED", Fixtures.autoParticulierWithTerm());

        Offer offer = callAs(other, () -> offers.offer(AUTO, AUTO_VERSION));

        assertThat(offer.variables()).filteredOn(Offer.OfferVariable::adjustment)
                .extracting(Offer.OfferVariable::code).containsExactly("remise");
        assertThat(callAs(tenant, () -> offers.offer(AUTO, AUTO_VERSION)).variables())
                .noneMatch(Offer.OfferVariable::adjustment);
    }

    @Test
    void l_offre_porte_le_questionnaire_et_les_bornes_des_variables_liees() {
        UUID other = PublishedProducts.newTenant();
        PublishedProducts.auto(other, "PUBLISHED", Fixtures.withQuestionnaire(Fixtures.autoParticulierWithPricing()));

        Offer.OfferQuestionnaire questionnaire = callAs(other, () -> offers.offer(AUTO, AUTO_VERSION)).questionnaire();

        assertThat(questionnaire.steps()).extracting(Offer.OfferStep::code, Offer.OfferStep::purpose).containsExactly(
                tuple("BESOIN", "NEED"), tuple("VEHICULE", "RISK"), tuple("CIRCULATION", "RISK"));
        assertThat(questionnaire.questions()).extracting(Offer.OfferQuestion::code).containsExactly(
                "usage", "puissanceFiscale", "energie", "valeurVenale", "antivol", "antivolMarque", "dateAchat", "zone",
                "transportRemunere");
        Offer.OfferQuestion puissance = questionnaire.questions().get(1);
        assertThat(puissance.variable()).isEqualTo("puissanceFiscale");
        assertThat(puissance.minimum()).isEqualByComparingTo("1");
        assertThat(puissance.maximum()).isEqualByComparingTo("50");
        assertThat(questionnaire.questions().get(3).minimum()).isEqualByComparingTo("0");
        assertThat(questionnaire.questions().get(2).options()).extracting(Offer.OfferOption::value)
                .containsExactly("ESSENCE", "DIESEL");
        assertThat(questionnaire.questions().get(5).showIf()).singleElement()
                .extracting(Offer.OfferCondition::question).isEqualTo("antivol");
        assertThat(callAs(tenant, () -> offers.offer(AUTO, AUTO_VERSION)).questionnaire()).isNull();
    }

    @Test
    void le_bareme_d_une_version_publiee() {
        PublishedProducts.version(tenant, "0.2", "RETIRED", "2027-08-21 09:30:00+00",
                Fixtures.withCommissions(Fixtures.autoParticulierWithPricing()));

        CommissionSchedule schedule = callAs(tenant, () -> offers.commissions(AUTO, "0.2"));

        assertThat(schedule.coverages())
                .extracting(CommissionSchedule.CoverageCommission::coverage,
                        CommissionSchedule.CoverageCommission::taxCategory)
                .containsExactly(tuple("RC", "AUTO_RC"), tuple("DEFENSE_RECOURS", "AUTO_DOMMAGES"),
                        tuple("BRIS_GLACES", "AUTO_DOMMAGES"), tuple("VOL", "AUTO_DOMMAGES"),
                        tuple("DOMMAGES", "AUTO_DOMMAGES"));
        assertThat(schedule.coverages().getFirst().rates())
                .containsExactly(Map.entry("GENERAL_AGENT", new BigDecimal("10")),
                        Map.entry("BROKER", new BigDecimal("12")));
        assertThat(schedule.rate("DOMMAGES", "BROKER")).isEqualByComparingTo("18");
        assertThat(schedule.rate("RC", "POINT_OF_SALE")).isEqualByComparingTo("0");
        assertThat(schedule.rate("INCONNUE", "BROKER")).isEqualByComparingTo("0");
        assertThat(callAs(tenant, () -> offers.commissions(AUTO, AUTO_VERSION)).coverages())
                .allSatisfy(coverage -> assertThat(coverage.rates()).isEmpty());
    }

    @Test
    void les_garanties_d_une_version_avec_nature_plafonds_et_franchises() {
        List<CoverageTerm> terms = callAs(tenant, () -> offers.coverageTerms(AUTO, AUTO_VERSION));

        assertThat(terms).extracting(CoverageTerm::code, CoverageTerm::nature).containsExactly(
                tuple("RC", "LIABILITY"), tuple("DEFENSE_RECOURS", "LEGAL_DEFENCE"),
                tuple("BRIS_GLACES", "GLASS_BREAKAGE"), tuple("VOL", "THEFT"), tuple("DOMMAGES", "OWN_DAMAGE"));
        assertThat(terms.getFirst().name()).isEqualTo(new LocalizedText("Responsabilité civile", "Third-party liability"));
        assertThat(terms.getFirst().limits())
                .containsExactly(new LocalizedText("illimité par sinistre", "unlimited per claim"));
        assertThat(terms.getFirst().deductibles()).isEmpty();
        assertThat(terms.get(1).limits())
                .containsExactly(new LocalizedText("1 000 000 GNF par sinistre", "1,000,000 GNF per claim"));
        assertThat(terms.get(2).deductibles()).containsExactly(new LocalizedText("50 000 GNF", "50,000 GNF"));
        assertThat(terms.get(4).limits()).containsExactly(
                new LocalizedText("100 % de la valeur assurée par sinistre", "100% of the sum insured per claim"));
        assertThat(terms.get(4).deductibles()).containsExactly(new LocalizedText(
                "10 % du sinistre, minimum 250 000 GNF", "10% of the claim, minimum 250,000 GNF"));
    }

    @Test
    void les_garanties_d_un_brouillon_ou_d_une_version_inconnue_sont_refusees() {
        PublishedProducts.version(tenant, "0.3", "DRAFT", "2027-08-21 09:30:00+00");

        assertThat(refusal(() -> offers.coverageTerms(AUTO, "0.3")).code()).isEqualTo(ErrorCode.PRODUCT_NOT_SELLABLE);
        assertThat(refusal(() -> offers.coverageTerms(AUTO, "9.9")).code()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    void le_bareme_d_un_brouillon_est_refuse() {
        PublishedProducts.version(tenant, "0.3", "DRAFT", "2027-08-21 09:30:00+00");

        assertThat(refusal(() -> offers.commissions(AUTO, "0.3")).code()).isEqualTo(ErrorCode.PRODUCT_NOT_SELLABLE);
        assertThat(refusal(() -> offers.commissions(AUTO, "9.9")).code()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    void une_version_suspendue_ou_inconnue_ne_se_vend_pas() {
        assertThat(refusal(() -> offers.offer(AUTO, "9.9")).code()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);

        PublishedProducts.setStatus(tenant, "SUSPENDED");
        BusinessException suspended = refusal(() -> offers.offer(AUTO, AUTO_VERSION));
        assertThat(suspended.code()).isEqualTo(ErrorCode.PRODUCT_NOT_SELLABLE);
        assertThat(suspended.detail().in("fr")).contains(AUTO).contains(AUTO_VERSION);

        PublishedProducts.setStatus(tenant, "RETIRED");
        assertThat(refusal(() -> offers.price(AUTO, AUTO_VERSION,
                new SaleRequest("TIERS", List.of(), tiersConakry(), EFFECT))).code())
                .isEqualTo(ErrorCode.PRODUCT_NOT_SELLABLE);
    }

    @Test
    void une_saisie_fausse_rend_400_avec_ses_pointeurs() {
        BusinessException refused = refusal(() -> offers.price(AUTO, AUTO_VERSION,
                new SaleRequest("TIERS", List.of("VOL"), Map.of("puissanceFiscale", NODES.numberNode(99)), EFFECT)));

        assertThat(refused.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(refused.violations()).extracting(FieldViolation::pointer)
                .contains("/options/0", "/inputs/puissanceFiscale", "/inputs/energie");
    }

    @Test
    void le_nom_du_produit_se_lit_meme_si_la_version_ne_se_vend_plus() {
        PublishedProducts.setStatus(tenant, "SUSPENDED");

        assertThat(callAs(tenant, () -> offers.productName(AUTO, AUTO_VERSION)))
                .hasValueSatisfying(name -> assertThat(name.in("en")).isEqualTo("Private Car Guinea"));
        assertThat(callAs(tenant, () -> offers.productName(AUTO, "9.9"))).isEmpty();
    }

    private BusinessException refusal(Runnable action) {
        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(() -> callAs(tenant, () -> {
            action.run();
            return null;
        }));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }
}
