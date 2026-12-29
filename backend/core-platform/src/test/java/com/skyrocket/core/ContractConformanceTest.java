package com.skyrocket.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.discovery.OpenApiDocuments;
import com.skyrocket.core.support.IntegrationTest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.JsonNode;

/**
 * Le code et les contrats OpenAPI décrivent la même API (§9.2, contract-first) : chaque opération des
 * contrats est servie, chaque route publiée figure dans un contrat, et la méthode Java qui la sert porte
 * le nom de son operationId.
 */
class ContractConformanceTest extends IntegrationTest {

    /** Routes publiées sous ces préfixes : elles doivent toutes être décrites par un contrat. */
    static final List<String> PUBLISHED_PREFIXES = List.of("/api/", "/.well-known/", "/openapi/", "/llms.txt",
            "/verify/", "/arazzo");

    /** Opérations servies par un filtre de Spring Security plutôt que par un contrôleur. */
    static final Map<String, String> FILTER_SERVED =
            Map.of("GET /.well-known/oauth-protected-resource", "getProtectedResourceMetadata");

    static final Set<String> HTTP_METHODS = Set.of("get", "put", "post", "delete", "patch", "head", "options", "trace");

    @Autowired
    OpenApiDocuments documents;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    @Autowired
    MockMvc mvc;

    /** « MÉTHODE chemin » → operationId, d'après le contrat agrégé. */
    Map<String, String> contractOperations() {
        JsonNode all = documents.find(OpenApiDocuments.ALL).orElseThrow();
        Map<String, String> operations = new TreeMap<>();
        all.get("paths").properties().forEach(path -> path.getValue().properties().forEach(operation -> {
            if (HTTP_METHODS.contains(operation.getKey())) {
                operations.put(
                        operation.getKey().toUpperCase() + " " + path.getKey(),
                        operation.getValue().get("operationId").asString());
            }
        }));
        return operations;
    }

    /** « MÉTHODE chemin » → nom de la méthode Java, pour les routes publiées des contrôleurs. */
    Map<String, String> servedOperations() {
        Map<String, String> operations = new TreeMap<>();
        mappings.getHandlerMethods().forEach((info, handler) -> {
            for (String pattern : info.getPatternValues()) {
                if (PUBLISHED_PREFIXES.stream().noneMatch(pattern::startsWith)) {
                    continue;
                }
                assertThat(info.getMethodsCondition().getMethods())
                        .as("la route %s doit déclarer sa méthode HTTP", pattern)
                        .isNotEmpty();
                info.getMethodsCondition().getMethods().forEach(method -> operations.put(
                        method.name() + " " + pattern, handler.getMethod().getName()));
            }
        });
        return operations;
    }

    @Test
    void chaque_operation_des_contrats_est_servie() {
        Map<String, String> served = new TreeMap<>(servedOperations());
        served.putAll(FILTER_SERVED);
        assertThat(served.keySet()).containsAll(contractOperations().keySet());
    }

    @Test
    void chaque_route_publiee_figure_dans_un_contrat() {
        assertThat(contractOperations().keySet()).containsAll(servedOperations().keySet());
    }

    @Test
    void chaque_methode_porte_le_nom_de_son_operation() {
        Map<String, String> contract = contractOperations();
        servedOperations().forEach((operation, method) -> assertThat(method)
                .as("méthode Java qui sert %s", operation)
                .isEqualTo(contract.get(operation)));
        FILTER_SERVED.forEach((operation, operationId) -> assertThat(contract).containsEntry(operation, operationId));
    }

    @Test
    void les_operations_servies_par_un_filtre_repondent() throws Exception {
        for (String operation : FILTER_SERVED.keySet()) {
            mvc.perform(get(operation.substring("GET ".length()))).andExpect(status().isOk());
        }
    }
}
