package com.skyrocket.core.product.studio;

import com.skyrocket.core.product.studio.pricing.PricingRequest;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * Corps d'une demande de simulation ({@code SimulationRequest} du contrat) : formule, options, valeurs des
 * variables et date facultative du pack juridictionnel. Seule la forme est vérifiée ici ; le moteur vérifie
 * ensuite chaque valeur contre le modèle.
 */
final class SimulationRequest {

    static final int MAX_OPTIONS = 100;
    static final int MAX_INPUTS = 100;
    private static final Set<String> FIELDS = Set.of("plan", "options", "inputs", "date");

    private SimulationRequest() {}

    /** Demande lue, ou 400 {@code VALIDATION_FAILED} avec un champ en cause par erreur de forme. */
    static PricingRequest read(JsonNode body) {
        List<FieldViolation> violations = new ArrayList<>();
        if (body == null || !body.isObject()) {
            violations.add(violation("", "INVALID_TYPE", "Objet JSON attendu.", "JSON object expected."));
            throw invalid(violations);
        }
        for (String field : body.propertyNames()) {
            if (!FIELDS.contains(field)) {
                violations.add(violation("/" + field, "UNKNOWN_FIELD", "Champ inconnu : " + field + ".",
                        "Unknown field: " + field + "."));
            }
        }
        String plan = null;
        JsonNode planNode = body.get("plan");
        if (planNode == null || planNode.isNull()) {
            violations.add(violation("/plan", "REQUIRED", "La formule est obligatoire.", "The plan is required."));
        } else if (!planNode.isString()) {
            violations.add(violation("/plan", "INVALID_TYPE", "Texte attendu.", "String expected."));
        } else {
            plan = planNode.asString();
        }
        List<String> options = new ArrayList<>();
        JsonNode optionsNode = body.get("options");
        if (optionsNode != null && !optionsNode.isNull()) {
            if (!optionsNode.isArray()) {
                violations.add(violation("/options", "INVALID_TYPE", "Liste attendue.", "Array expected."));
            } else if (optionsNode.size() > MAX_OPTIONS) {
                violations.add(violation("/options", "TOO_MANY", MAX_OPTIONS + " éléments au plus.",
                        MAX_OPTIONS + " items at most."));
            } else {
                for (int i = 0; i < optionsNode.size(); i++) {
                    if (optionsNode.get(i).isString()) {
                        options.add(optionsNode.get(i).asString());
                    } else {
                        violations.add(violation("/options/" + i, "INVALID_TYPE", "Texte attendu.", "String expected."));
                    }
                }
            }
        }
        Map<String, JsonNode> inputs = new LinkedHashMap<>();
        JsonNode inputsNode = body.get("inputs");
        if (inputsNode != null && !inputsNode.isNull()) {
            if (!inputsNode.isObject()) {
                violations.add(violation("/inputs", "INVALID_TYPE", "Objet JSON attendu.", "JSON object expected."));
            } else if (inputsNode.size() > MAX_INPUTS) {
                violations.add(violation("/inputs", "TOO_MANY", MAX_INPUTS + " éléments au plus.",
                        MAX_INPUTS + " items at most."));
            } else {
                for (var input : inputsNode.properties()) {
                    inputs.put(input.getKey(), input.getValue());
                }
            }
        }
        LocalDate date = null;
        JsonNode dateNode = body.get("date");
        if (dateNode != null && !dateNode.isNull()) {
            try {
                date = LocalDate.parse(dateNode.isString() ? dateNode.asString() : "", DateTimeFormatter.ISO_LOCAL_DATE);
            } catch (DateTimeParseException e) {
                violations.add(violation("/date", "INVALID_FORMAT",
                        "Date attendue au format AAAA-MM-JJ, par exemple 2027-01-01.",
                        "Date expected as YYYY-MM-DD, for example 2027-01-01."));
            }
        }
        if (!violations.isEmpty()) {
            throw invalid(violations);
        }
        return new PricingRequest(plan, options, inputs, date);
    }

    private static FieldViolation violation(String pointer, String code, String fr, String en) {
        return new FieldViolation(pointer, code, LocalizedMessage.of(fr, en));
    }

    private static BusinessException invalid(List<FieldViolation> violations) {
        return new BusinessException(
                ErrorCode.VALIDATION_FAILED,
                LocalizedMessage.of(
                        "La demande de simulation est mal formée (" + violations.size() + " erreur(s)) : voir errors.",
                        "The simulation request is malformed (" + violations.size() + " error(s)): see errors."),
                violations,
                List.of());
    }
}
