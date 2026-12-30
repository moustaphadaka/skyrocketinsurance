package com.skyrocket.core.policy;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Le contrat publié des contrats (contracts/openapi/policy.yaml) liste chaque nature de document que le module range
 * sur un contrat ({@link PolicyDocuments}), et sa description les nomme.
 */
class PolicyDocumentKindContractTest {

    @Test
    void les_natures_de_documents_du_contrat_suivent_le_module() throws IOException, IllegalAccessException {
        JsonNode contract;
        try (InputStream in = PolicyDocumentKindContractTest.class.getResourceAsStream("/openapi/policy.yaml")) {
            assertThat(in).as("contrat policy.yaml sur le classpath").isNotNull();
            contract = new YAMLMapper().readTree(in);
        }
        List<String> published = new ArrayList<>();
        contract.at("/components/schemas/PolicyDocument/properties/kind/enum")
                .forEach(kind -> published.add(kind.asString()));
        List<String> kinds = new ArrayList<>();
        for (Field field : PolicyDocuments.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == String.class
                    && !field.getName().equals("OBJECT_TYPE")) {
                field.setAccessible(true);
                kinds.add((String) field.get(null));
            }
        }

        assertThat(kinds).contains("FORMAL_NOTICE");
        assertThat(published).containsAll(kinds).containsAll(Arrays.asList("ATTESTATION", "ATTESTATION_DUPLICATE"));
        assertThat(contract.at("/components/schemas/PolicyDocument/description").asString())
                .contains("FORMAL_NOTICE");
    }
}
