package com.skyrocket.core.product.studio;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Définitions de produit de test. */
public final class Fixtures {

    public static final JsonMapper JSON = JsonMapper.builder().build();

    private Fixtures() {}

    /** « Auto Particulier Guinée » : trois formules, cinq garanties, toutes les vérifications satisfaites. */
    public static ObjectNode autoParticulier() {
        try (InputStream in = Fixtures.class.getResourceAsStream("/product/studio/auto-particulier-gn.json")) {
            return (ObjectNode) JSON.readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** « Auto Particulier Guinée » avec son modèle tarifaire et trois jeux de tests justes et couvrants. */
    public static ObjectNode autoParticulierWithPricing() {
        ObjectNode definition = autoParticulier();
        definition.set("pricing", pricing());
        return definition;
    }

    /**
     * Ajoute à une définition trois règles de souscription : renvoi de niveau 2 au-delà de 150 000 000 de valeur
     * vénale, exclusion au-delà de 40 CV, avertissement sans antivol au-delà de 50 000 000. Rend la définition.
     */
    public static ObjectNode withRules(ObjectNode definition) {
        ArrayNode rules = ((ObjectNode) definition.get("pricing")).putArray("rules");
        rule(rules, "VALEUR_ELEVEE", "REFERRAL", "valeurVenale > 150000000.0",
                "Valeur vénale supérieure à 150 000 000 GNF.", "Market value above GNF 150,000,000.").put("level", 2);
        rule(rules, "PUISSANCE_HORS_CIBLE", "EXCLUSION", "puissanceFiscale > 40.0",
                "Véhicule de plus de 40 CV : hors de la cible du produit.", "Vehicle above 40 HP: outside the product target.");
        rule(rules, "SANS_ANTIVOL", "WARNING", "!antivol && valeurVenale > 50000000.0",
                "Véhicule de valeur sans antivol homologué.", "Valuable vehicle without an approved anti-theft device.");
        return definition;
    }

    /**
     * Barème de commission d'« Auto Particulier Guinée » (§4, rubrique « Distribution ») : responsabilité civile
     * (AUTO_RC) à 10 % pour les agents généraux et 12 % pour les courtiers, garanties de dommages (AUTO_DOMMAGES)
     * à 15 % et 18 %. Sans plafond dans le pack GN 2000.1 ; le pack GN 2999.1 plafonne AUTO_RC à 10 %. Rend la
     * définition.
     */
    public static ObjectNode withCommissions(ObjectNode definition) {
        for (JsonNode coverage : definition.get("coverages")) {
            boolean liability = "AUTO_RC".equals(coverage.get("taxCategory").asString());
            ArrayNode rates = ((ObjectNode) coverage).putArray("commissions");
            rates.addObject().put("channel", "GENERAL_AGENT").put("percent", liability ? "10" : "15");
            rates.addObject().put("channel", "BROKER").put("percent", liability ? "12" : "18");
        }
        return definition;
    }

    /**
     * Questionnaire d'« Auto Particulier Guinée » : besoin (usage), véhicule (puissance, énergie, valeur vénale,
     * antivol, marque de l'antivol posée si antivol, date d'achat posée au-delà de 50 000 000), circulation (zone,
     * transport rémunéré). Chaque variable tarifaire est demandée par une question liée. Indices des questions :
     * 0 usage, 1 puissanceFiscale, 2 energie, 3 valeurVenale, 4 antivol, 5 antivolMarque, 6 dateAchat, 7 zone,
     * 8 transportRemunere.
     */
    public static ObjectNode withQuestionnaire(ObjectNode definition) {
        ObjectNode questionnaire = definition.putObject("questionnaire");
        ArrayNode steps = questionnaire.putArray("steps");
        step(steps, "BESOIN", "Votre besoin", "Your needs", "NEED");
        step(steps, "VEHICULE", "Le véhicule", "The vehicle", "RISK");
        step(steps, "CIRCULATION", "Circulation et usage", "Driving and use", "RISK");
        ArrayNode questions = questionnaire.putArray("questions");
        ObjectNode usage = question(questions, "usage", "BESOIN", "LIST", "Usage du véhicule", "Vehicle use", true, false);
        option(usage, "PRIVE", "Usage privé", "Private use");
        option(usage, "PROFESSIONNEL", "Déplacements professionnels", "Business travel");
        question(questions, "puissanceFiscale", "VEHICULE", "NUMBER", "Puissance fiscale", "Fiscal horsepower", true, true)
                .put("variable", "puissanceFiscale");
        ObjectNode energie = question(questions, "energie", "VEHICULE", "LIST", "Énergie", "Fuel", true, true)
                .put("variable", "energie");
        option(energie, "ESSENCE", "Essence", "Petrol");
        option(energie, "DIESEL", "Gazole", "Diesel");
        question(questions, "valeurVenale", "VEHICULE", "AMOUNT", "Valeur vénale", "Market value", true, true)
                .put("variable", "valeurVenale");
        ObjectNode antivol = question(questions, "antivol", "VEHICULE", "BOOLEAN", "Antivol agréé",
                "Approved anti-theft device", true, true).put("variable", "antivol");
        antivol.putObject("help").put("fr", "Dispositif homologué par l'assureur.").put("en", "Device approved by the insurer.");
        ObjectNode marque = question(questions, "antivolMarque", "VEHICULE", "TEXT", "Marque et modèle de l'antivol",
                "Anti-theft device make and model", true, true).put("maxLength", 100);
        marque.putArray("showIf").addObject().put("question", "antivol").putArray("values").add(true);
        ObjectNode achat = question(questions, "dateAchat", "VEHICULE", "DATE", "Date d'achat", "Purchase date", false, true);
        achat.putArray("showIf").addObject().put("question", "valeurVenale").put("minimum", "50000000");
        ObjectNode zone = question(questions, "zone", "CIRCULATION", "LIST", "Zone de circulation", "Driving area", true, true)
                .put("variable", "zone");
        option(zone, "CONAKRY", "Conakry", "Conakry");
        option(zone, "INTERIEUR", "Intérieur du pays", "Inland");
        question(questions, "transportRemunere", "CIRCULATION", "BOOLEAN",
                "Le véhicule transporte-t-il des personnes contre rémunération ?",
                "Does the vehicle carry passengers for payment?", true, true);
        return definition;
    }

    private static void step(ArrayNode steps, String code, String fr, String en, String purpose) {
        ObjectNode step = steps.addObject().put("code", code);
        step.putObject("title").put("fr", fr).put("en", en);
        step.put("purpose", purpose);
    }

    private static ObjectNode question(
            ArrayNode questions, String code, String step, String type, String fr, String en, boolean required,
            boolean contractual) {
        ObjectNode question = questions.addObject().put("code", code).put("step", step).put("type", type);
        question.putObject("label").put("fr", fr).put("en", en);
        question.put("required", required).put("contractual", contractual);
        return question;
    }

    private static void option(ObjectNode question, String value, String fr, String en) {
        ArrayNode options = question.has("options") ? (ArrayNode) question.get("options") : question.putArray("options");
        ObjectNode option = options.addObject().put("value", value);
        option.putObject("label").put("fr", fr).put("en", en);
    }

    /** Question {@code index} du questionnaire de la définition. */
    public static ObjectNode question(JsonNode definition, int index) {
        return (ObjectNode) definition.get("questionnaire").get("questions").get(index);
    }

    /** Ajoute une règle de souscription à la liste et la rend. */
    public static ObjectNode rule(ArrayNode rules, String code, String effect, String condition, String fr, String en) {
        ObjectNode rule = rules.addObject().put("code", code).put("effect", effect).put("condition", condition);
        rule.putObject("message").put("fr", fr).put("en", en);
        return rule;
    }

    /** Modèle tarifaire d'« Auto Particulier Guinée » seul. */
    public static ObjectNode pricing() {
        try (InputStream in = Fixtures.class.getResourceAsStream("/product/studio/auto-particulier-pricing.json")) {
            return (ObjectNode) JSON.readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * « Auto Particulier Guinée » avec remise bornée (remise, de -20 à 0 %), durée en mois (dureeMois, table
     * COURT_TERME sur la RC, prorata sur la défense-recours) et fractionnement (ANNUEL, SEMESTRIEL à 3 %,
     * TRIMESTRIEL à 5 %, MENSUEL à 8 %). Les trois jeux de tests d'origine restent annuels, sans remise ;
     * trois jeux de court terme couvrent la table COURT_TERME.
     */
    public static ObjectNode autoParticulierWithTerm() {
        ObjectNode definition = autoParticulierWithPricing();
        ObjectNode pricing = (ObjectNode) definition.get("pricing");
        ArrayNode variables = (ArrayNode) pricing.get("variables");
        ObjectNode remise = variables.addObject().put("code", "remise");
        remise.putObject("label").put("fr", "Remise commerciale (%)").put("en", "Commercial discount (%)");
        remise.put("type", "NUMBER").put("minimum", "-20").put("maximum", "0");
        ObjectNode duree = variables.addObject().put("code", "dureeMois");
        duree.putObject("label").put("fr", "Durée (mois)").put("en", "Term (months)");
        duree.put("type", "NUMBER").put("minimum", "1").put("maximum", "12");
        ObjectNode fractionnement = variables.addObject().put("code", "fractionnement");
        fractionnement.putObject("label").put("fr", "Fractionnement").put("en", "Instalments");
        fractionnement.put("type", "TEXT");
        fractionnement.putArray("values").add("ANNUEL").add("SEMESTRIEL").add("TRIMESTRIEL").add("MENSUEL");
        ObjectNode table = ((ArrayNode) pricing.get("tables")).addObject().put("code", "COURT_TERME");
        table.putObject("label").put("fr", "Coefficients de court terme").put("en", "Short-term coefficients");
        table.put("hitPolicy", "FIRST");
        table.putArray("inputs").add("dureeMois");
        ArrayNode rows = table.putArray("rows");
        rows.addObject().put("result", "0.15").putArray("when").add("<= 1");
        rows.addObject().put("result", "0.35").putArray("when").add("<= 3");
        rows.addObject().put("result", "0.6").putArray("when").add("<= 6");
        rows.addObject().put("result", "1").putArray("when").add("-");
        ArrayNode rc = (ArrayNode) pricing.get("coverages").get(0).get("steps");
        rc.insertObject(3).put("type", "ADJUSTMENT").put("variable", "remise");
        rc.addObject().put("type", "DURATION").put("table", "COURT_TERME");
        ((ArrayNode) pricing.get("coverages").get(1).get("steps")).addObject().put("type", "DURATION");
        pricing.putObject("term").put("variable", "dureeMois");
        ObjectNode instalments = pricing.putObject("instalments").put("variable", "fractionnement");
        ArrayNode options = instalments.putArray("options");
        options.addObject().put("value", "ANNUEL").put("months", 12).put("loading", "0");
        options.addObject().put("value", "SEMESTRIEL").put("months", 6).put("loading", "3");
        options.addObject().put("value", "TRIMESTRIEL").put("months", 3).put("loading", "5");
        options.addObject().put("value", "MENSUEL").put("months", 1).put("loading", "8");
        ArrayNode tests = (ArrayNode) pricing.get("tests");
        for (JsonNode test : tests) {
            ((ObjectNode) test.get("inputs")).put("remise", 0).put("dureeMois", 12).put("fractionnement", "ANNUEL");
        }
        ObjectNode base = (ObjectNode) tests.get(0);
        shortTerm(tests, base, "COURT_TERME_1M", 0, 1, "ANNUEL", "18000", "1250", "19250");
        shortTerm(tests, base, "COURT_TERME_3M_REMISE", -10, 3, "ANNUEL", "37800", "3750", "41550");
        shortTerm(tests, base, "COURT_TERME_6M_TRIMESTRIEL", 0, 6, "TRIMESTRIEL", "75600", "7875", "83475");
        return definition;
    }

    private static void shortTerm(
            ArrayNode tests, ObjectNode base, String code, int remise, int months, String instalments, String rc,
            String defense, String total) {
        ObjectNode test = tests.addObject().put("code", code).put("plan", "TIERS");
        ObjectNode inputs = (ObjectNode) base.get("inputs").deepCopy();
        inputs.put("remise", remise).put("dureeMois", months).put("fractionnement", instalments);
        test.set("inputs", inputs);
        ObjectNode expected = test.putObject("expected");
        expected.putObject("coverages").put("RC", rc).put("DEFENSE_RECOURS", defense);
        expected.put("total", total);
    }

    public static ObjectNode pricingTable(JsonNode definition, int index) {
        return (ObjectNode) definition.get("pricing").get("tables").get(index);
    }

    public static ObjectNode pricingStep(JsonNode definition, int coverageIndex, int stepIndex) {
        return (ObjectNode) definition.get("pricing").get("coverages").get(coverageIndex).get("steps").get(stepIndex);
    }

    public static ObjectNode coverage(JsonNode definition, int index) {
        return (ObjectNode) definition.get("coverages").get(index);
    }

    public static ObjectNode plan(JsonNode definition, int index) {
        return (ObjectNode) definition.get("plans").get(index);
    }

    public static ArrayNode planCoverages(JsonNode definition, int planIndex) {
        return (ArrayNode) plan(definition, planIndex).get("coverages");
    }
}
