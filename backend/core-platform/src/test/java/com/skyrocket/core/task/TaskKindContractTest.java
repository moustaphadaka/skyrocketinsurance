package com.skyrocket.core.task;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** Le contrat publié des tâches (contracts/openapi/task.yaml) liste exactement les types de tâche du cœur. */
class TaskKindContractTest {

    @Test
    void les_types_de_taches_du_contrat_suivent_l_enumeration() throws IOException {
        JsonNode contract;
        try (InputStream in = TaskKindContractTest.class.getResourceAsStream("/openapi/task.yaml")) {
            assertThat(in).as("contrat task.yaml sur le classpath").isNotNull();
            contract = new YAMLMapper().readTree(in);
        }
        List<String> published = new ArrayList<>();
        contract.at("/components/schemas/TaskKind/enum").forEach(kind -> published.add(kind.asString()));

        assertThat(published).containsExactlyInAnyOrderElementsOf(
                Arrays.stream(TaskKind.values()).map(Enum::name).toList());
        assertThat(contract.at("/components/schemas/TaskKind/description").asString())
                .contains("PREMIUM_FOLLOW_UP").contains("REFUND_PAYMENT");
    }
}
