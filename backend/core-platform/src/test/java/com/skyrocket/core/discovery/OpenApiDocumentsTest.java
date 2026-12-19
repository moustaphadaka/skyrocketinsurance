package com.skyrocket.core.discovery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

class OpenApiDocumentsTest {

    private final YAMLMapper yaml = new YAMLMapper();

    private JsonNode doc(String text) {
        return yaml.readTree(text);
    }

    private static final String PLATFORM = """
            openapi: 3.1.0
            info: { title: Plateforme, version: 1.0.0 }
            tags: [ { name: discovery } ]
            paths:
              /llms.txt:
                get: { operationId: getLlmsTxt, security: [] }
            components:
              schemas:
                Problem: { type: object, required: [code] }
            """;

    private static final String CATALOG = """
            openapi: 3.1.0
            info: { title: Catalogue, version: 1.0.0 }
            security: [ { bearerAuth: [] } ]
            tags: [ { name: catalog } ]
            paths:
              /api/v1/catalog/products:
                get: { operationId: listCatalogProducts }
            components:
              securitySchemes:
                bearerAuth: { type: http, scheme: bearer }
              schemas:
                Problem: { type: object, required: [code] }
            """;

    private Map<String, JsonNode> docs(String... texts) {
        Map<String, JsonNode> docs = new LinkedHashMap<>();
        for (int i = 0; i < texts.length; i++) {
            docs.put("doc" + i, doc(texts[i]));
        }
        return docs;
    }

    @Test
    void agrege_les_chemins_les_composants_et_les_etiquettes() {
        JsonNode all = OpenApiDocuments.merge(docs(PLATFORM, CATALOG));

        assertThat(all.get("openapi").asString()).isEqualTo("3.1.0");
        assertThat(all.get("paths").has("/llms.txt")).isTrue();
        assertThat(all.get("paths").has("/api/v1/catalog/products")).isTrue();
        assertThat(all.get("components").get("schemas").has("Problem")).isTrue();
        assertThat(all.get("components").get("securitySchemes").has("bearerAuth")).isTrue();
        assertThat(all.get("tags")).hasSize(2);
    }

    @Test
    void la_securite_globale_d_un_contrat_descend_sur_ses_operations() {
        JsonNode all = OpenApiDocuments.merge(docs(PLATFORM, CATALOG));

        assertThat(all.has("security")).isFalse();
        JsonNode listOperation = all.get("paths").get("/api/v1/catalog/products").get("get");
        assertThat(listOperation.get("security").get(0).has("bearerAuth")).isTrue();
        assertThat(all.get("paths").get("/llms.txt").get("get").get("security")).isEmpty();
    }

    @Test
    void refuse_deux_definitions_differentes_d_un_meme_composant() {
        String conflicting = CATALOG.replace("required: [code]", "required: [code, title]");

        assertThatThrownBy(() -> OpenApiDocuments.merge(docs(PLATFORM, conflicting)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Problem");
    }

    @Test
    void refuse_un_chemin_decrit_par_deux_contrats() {
        assertThatThrownBy(() -> OpenApiDocuments.merge(docs(PLATFORM, PLATFORM)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("/llms.txt");
    }
}
