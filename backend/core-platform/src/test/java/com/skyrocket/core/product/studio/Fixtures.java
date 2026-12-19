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

    /** Modèle tarifaire d'« Auto Particulier Guinée » seul. */
    public static ObjectNode pricing() {
        try (InputStream in = Fixtures.class.getResourceAsStream("/product/studio/auto-particulier-pricing.json")) {
            return (ObjectNode) JSON.readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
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
