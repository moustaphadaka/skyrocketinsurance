package com.skyrocket.core.common.security.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Niveau de risque des opérations, lu dans les contrats OpenAPI (x-agent-risk). */
class OperationRiskCatalogTest {

    static final String QUOTE = "/api/v1/quotes/0b6f3c2e-6a1d-4a59-9a3e-2f1c8d7e6b5a";

    final OperationRiskCatalog catalog = OperationRiskCatalog.fromClasspath();

    @Test
    void une_operation_a_parametre_est_retrouvee() {
        assertThat(catalog.find("POST", QUOTE + "/issue"))
                .contains(new OperationRiskCatalog.Operation("issueQuote", AgentRisk.HIGH));
    }

    @Test
    void le_chemin_le_plus_precis_l_emporte() {
        assertThat(catalog.find("GET", QUOTE)).contains(new OperationRiskCatalog.Operation("getQuote", AgentRisk.READ));
        assertThat(catalog.find("POST", QUOTE + "/pricing"))
                .contains(new OperationRiskCatalog.Operation("priceQuote", AgentRisk.LOW));
    }

    @Test
    void un_chemin_inconnu_n_est_pas_trouve() {
        assertThat(catalog.find("GET", "/api/v1/inconnu")).isEmpty();
        assertThat(catalog.find("DELETE", "/api/v1/quotes")).isEmpty();
        assertThat(catalog.find("GET", QUOTE + "/inconnu")).isEmpty();
    }

    @Test
    void toutes_les_operations_des_contrats_sont_chargees() throws IOException {
        long declared;
        try (Stream<Path> files = Files.list(Path.of("../../contracts/openapi"))) {
            declared = files.filter(file -> file.toString().endsWith(".yaml"))
                    .flatMap(file -> {
                        try {
                            return Files.readAllLines(file).stream();
                        } catch (IOException error) {
                            throw new IllegalStateException(error);
                        }
                    })
                    .filter(line -> line.strip().startsWith("operationId:"))
                    .count();
        }
        assertThat(catalog.size()).isEqualTo(declared).isGreaterThan(100);
    }

    @Test
    void le_niveau_de_risque_se_lit_en_minuscules() {
        assertThat(AgentRisk.of("critical")).isEqualTo(AgentRisk.CRITICAL);
        assertThat(AgentRisk.LOW.allows(AgentRisk.READ)).isTrue();
        assertThat(AgentRisk.LOW.allows(AgentRisk.HIGH)).isFalse();
    }
}
