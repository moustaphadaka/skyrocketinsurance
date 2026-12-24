package com.skyrocket.core.quote;

import static com.skyrocket.core.common.tenancy.TenantContext.callAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.product.studio.Fixtures;
import com.skyrocket.core.product.studio.PublishedProducts;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongConsumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** Devis déclaré par le questionnaire de la version (§5.1, §5.2) : réponses, questions masquées, déclaration. */
class QuoteQuestionnaireTest extends IntegrationTest {

    static final JsonNodeFactory NODES = JsonNodeFactory.instance;
    static final Actor AGENT = new Actor("sub-agent", "agent", Set.of("UNDERWRITER"));
    static final LongConsumer ANY = version -> {};

    @Autowired
    QuoteService service;

    UUID tenant;
    UUID diallo;
    LocalDate effect;

    @BeforeEach
    void productWithQuestionnaire() {
        tenant = PublishedProducts.newTenant();
        PublishedProducts.auto(tenant, "PUBLISHED", Fixtures.withQuestionnaire(Fixtures.autoParticulierWithPricing()));
        diallo = QuoteFixtures.party(tenant, "Mamadou", "Diallo");
        effect = LocalDate.now(ZoneOffset.UTC).plusDays(10);
    }

    /** Réponses complètes : privé, 7 CV, essence, 5 000 000 GNF, sans antivol, Conakry, sans transport rémunéré. */
    static Map<String, JsonNode> answers() {
        Map<String, JsonNode> answers = new LinkedHashMap<>();
        answers.put("usage", NODES.stringNode("PRIVE"));
        answers.put("puissanceFiscale", NODES.numberNode(7));
        answers.put("energie", NODES.stringNode("ESSENCE"));
        answers.put("valeurVenale", NODES.numberNode(5000000));
        answers.put("antivol", NODES.booleanNode(false));
        answers.put("zone", NODES.stringNode("CONAKRY"));
        answers.put("transportRemunere", NODES.booleanNode(false));
        return answers;
    }

    private QuoteInput input(Map<String, JsonNode> answers) {
        return new QuoteInput(diallo, PublishedProducts.AUTO, PublishedProducts.AUTO_VERSION, "TIERS", List.of(),
                Map.of(), answers, effect);
    }

    private <T> T as(Supplier<T> work) {
        return callAs(tenant, work);
    }

    private BusinessException refusal(Runnable action) {
        Throwable thrown = catchThrowable(() -> as(() -> {
            action.run();
            return null;
        }));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }

    private static List<String> pointers(BusinessException refused) {
        return refused.violations().stream().map(FieldViolation::pointer).toList();
    }

    @Test
    void les_reponses_alimentent_les_variables_liees() {
        Quote created = as(() -> service.create(AGENT, input(answers())));

        assertThat(created.answers()).containsOnlyKeys(answers().keySet());
        assertThat(created.inputs()).containsOnlyKeys("puissanceFiscale", "energie", "valeurVenale", "antivol", "zone");
        assertThat(created.inputs().get("zone").asString()).isEqualTo("CONAKRY");
        Quote priced = as(() -> service.price(AGENT, created.id(), ANY));
        assertThat(priced.status()).isEqualTo(QuoteStatus.PRICED);
        assertThat(priced.total()).isPositive();
    }

    @Test
    void une_question_masquee_perd_sa_reponse() {
        Map<String, JsonNode> answers = answers();
        answers.put("antivolMarque", NODES.stringNode("Kryptos K2"));
        answers.put("dateAchat", NODES.stringNode("2024-03-01"));

        Quote created = as(() -> service.create(AGENT, input(answers)));

        assertThat(created.answers()).doesNotContainKeys("antivolMarque", "dateAchat");
        answers.put("antivol", NODES.booleanNode(true));
        answers.put("valeurVenale", NODES.numberNode(60000000));
        Quote updated = as(() -> service.update(AGENT, created.id(), input(answers), ANY));
        assertThat(updated.answers()).containsKeys("antivolMarque", "dateAchat");
        assertThat(updated.answers().get("antivolMarque").asString()).isEqualTo("Kryptos K2");
    }

    @Test
    void un_brouillon_s_enregistre_incomplet() {
        Map<String, JsonNode> partial = new LinkedHashMap<>();
        partial.put("usage", NODES.stringNode("PRIVE"));
        partial.put("puissanceFiscale", NODES.numberNode(7));

        Quote created = as(() -> service.create(AGENT, input(partial)));

        assertThat(created.status()).isEqualTo(QuoteStatus.DRAFT);
        assertThat(created.answers()).containsOnlyKeys("usage", "puissanceFiscale");
        assertThat(created.inputs()).containsOnlyKeys("puissanceFiscale");
    }

    @Test
    void une_question_obligatoire_sans_reponse_bloque_la_tarification() {
        Map<String, JsonNode> partial = answers();
        partial.remove("usage");
        partial.remove("zone");
        partial.put("antivol", NODES.booleanNode(true));
        Quote created = as(() -> service.create(AGENT, input(partial)));

        BusinessException priced = refusal(() -> service.price(AGENT, created.id(), ANY));
        BusinessException compared = refusal(() -> service.compare(AGENT, created.id()));

        assertThat(priced.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(priced.violations()).extracting(FieldViolation::pointer, FieldViolation::code).containsExactly(
                tuple("/answers/usage", "REQUIRED"), tuple("/answers/antivolMarque", "REQUIRED"),
                tuple("/answers/zone", "REQUIRED"));
        assertThat(pointers(compared)).containsExactly("/answers/usage", "/answers/antivolMarque", "/answers/zone");
    }

    @Test
    void une_reponse_hors_bornes_est_refusee_sous_sa_question() {
        Map<String, JsonNode> answers = answers();
        answers.put("puissanceFiscale", NODES.numberNode(60));
        answers.put("energie", NODES.stringNode("ELECTRIQUE"));
        answers.put("transportRemunere", NODES.stringNode("non"));
        answers.put("couleur", NODES.stringNode("rouge"));

        BusinessException refused = refusal(() -> service.create(AGENT, input(answers)));

        assertThat(refused.violations()).extracting(FieldViolation::pointer, FieldViolation::code).containsExactly(
                tuple("/answers/puissanceFiscale", "OUT_OF_RANGE"), tuple("/answers/energie", "INVALID_VALUE"),
                tuple("/answers/transportRemunere", "INVALID_TYPE"), tuple("/answers/couleur", "UNKNOWN_FIELD"));
    }

    @Test
    void une_erreur_du_moteur_s_affiche_sous_la_question_liee() {
        UUID other = PublishedProducts.newTenant();
        PublishedProducts.auto(other, "PUBLISHED", withSaleQuestions(
                Fixtures.withQuestionnaire(Fixtures.autoParticulierWithTerm())));
        UUID client = QuoteFixtures.party(other, "Aïssatou", "Barry");
        QuoteFixtures.delegate(other, "agent", 10, 1);
        Map<String, JsonNode> answers = answers();
        answers.put("remise", NODES.numberNode(-15));
        answers.put("duree", NODES.numberNode(12));
        answers.put("paiement", NODES.stringNode("ANNUEL"));
        Quote created = callAs(other, () -> service.create(AGENT, new QuoteInput(client, PublishedProducts.AUTO,
                PublishedProducts.AUTO_VERSION, "TIERS", List.of(), Map.of(), answers, effect)));

        Throwable thrown = catchThrowable(() -> callAs(other, () -> service.price(AGENT, created.id(), ANY)));

        assertThat(thrown).isInstanceOf(BusinessException.class);
        assertThat(((BusinessException) thrown).violations())
                .extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/answers/remise", "DISCOUNT_ABOVE_DELEGATION"));
        assertThat(created.inputs()).containsKeys("remise", "dureeMois", "fractionnement");
    }

    /** Étape « Conditions » (SALE) : remise, durée (question « duree ») et fractionnement (question « paiement »). */
    static ObjectNode withSaleQuestions(ObjectNode definition) {
        ObjectNode questionnaire = (ObjectNode) definition.get("questionnaire");
        ObjectNode step = ((ArrayNode) questionnaire.get("steps")).addObject().put("code", "CONDITIONS")
                .put("purpose", "SALE");
        step.putObject("title").put("fr", "Conditions de vente").put("en", "Sale terms");
        ArrayNode questions = (ArrayNode) questionnaire.get("questions");
        saleQuestion(questions, "remise", "NUMBER", "remise", "Remise commerciale (%)", "Discount (%)");
        saleQuestion(questions, "duree", "NUMBER", "dureeMois", "Durée (mois)", "Term (months)");
        ObjectNode paiement = saleQuestion(questions, "paiement", "LIST", "fractionnement", "Paiement", "Payment");
        ArrayNode options = paiement.putArray("options");
        for (String value : List.of("ANNUEL", "SEMESTRIEL", "TRIMESTRIEL", "MENSUEL")) {
            options.addObject().put("value", value).putObject("label").put("fr", value).put("en", value);
        }
        return definition;
    }

    private static ObjectNode saleQuestion(ArrayNode questions, String code, String type, String variable, String fr,
            String en) {
        ObjectNode question = questions.addObject().put("code", code).put("step", "CONDITIONS").put("type", type)
                .put("required", true).put("contractual", false).put("variable", variable);
        question.putObject("label").put("fr", fr).put("en", en);
        return question;
    }

    @Test
    void les_variables_ne_se_saisissent_plus_directement() {
        BusinessException refused = refusal(() -> service.create(AGENT, new QuoteInput(diallo,
                PublishedProducts.AUTO, PublishedProducts.AUTO_VERSION, "TIERS", List.of(),
                QuoteFixtures.tiersConakry(), answers(), effect)));

        assertThat(refused.violations()).extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/inputs", "INVALID_VALUE"));
        assertThat(refused.violations().getFirst().message().fr()).contains("questionnaire");
    }

    @Test
    void l_emission_archive_la_declaration() {
        Map<String, JsonNode> answers = answers();
        answers.put("antivol", NODES.booleanNode(true));
        answers.put("antivolMarque", NODES.stringNode("Kryptos K2"));
        Quote created = as(() -> service.create(AGENT, input(answers)));
        as(() -> service.price(AGENT, created.id(), ANY));

        Quote issued = as(() -> service.issue(AGENT, created.id(), ANY));

        Quote.Declaration declaration = issued.declaration();
        assertThat(declaration.declaredAt()).isEqualTo(issued.issuedAt());
        assertThat(declaration.answers()).extracting(Quote.DeclaredAnswer::code).containsExactly(
                "usage", "puissanceFiscale", "energie", "valeurVenale", "antivol", "antivolMarque", "zone",
                "transportRemunere");
        Quote.DeclaredAnswer usage = declaration.answers().getFirst();
        assertThat(usage.purpose()).isEqualTo("NEED");
        assertThat(usage.contractual()).isFalse();
        assertThat(usage.answerLabel().fr()).isEqualTo("Usage privé");
        assertThat(usage.answerLabel().en()).isEqualTo("Private use");
        Quote.DeclaredAnswer transport = declaration.answers().getLast();
        assertThat(transport.purpose()).isEqualTo("RISK");
        assertThat(transport.contractual()).isTrue();
        assertThat(transport.label().fr()).isEqualTo("Le véhicule transporte-t-il des personnes contre rémunération ?");
        assertThat(transport.label().en()).isEqualTo("Does the vehicle carry passengers for payment?");
        assertThat(transport.answer().asBoolean()).isFalse();
        assertThat(transport.answerLabel()).isNull();
        assertThat(as(() -> service.find(AGENT, issued.id())).declaration()).isEqualTo(declaration);
    }

    @Test
    void une_revision_repart_sans_declaration() {
        Quote created = as(() -> service.create(AGENT, input(answers())));
        as(() -> service.price(AGENT, created.id(), ANY));
        Quote issued = as(() -> service.issue(AGENT, created.id(), ANY));

        Quote next = as(() -> service.revise(AGENT, issued.id(), ANY));

        assertThat(next.answers()).isEqualTo(issued.answers());
        assertThat(next.inputs()).isEqualTo(issued.inputs());
        assertThat(next.declaration()).isNull();
        assertThat(as(() -> service.find(AGENT, issued.id())).declaration()).isNotNull();
    }
}
