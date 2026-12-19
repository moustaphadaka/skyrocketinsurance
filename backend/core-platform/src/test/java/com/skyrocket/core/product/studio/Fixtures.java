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
