package com.skyrocket.gateway.core;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Réponse d'erreur du cœur (problème RFC 9457), ou cœur injoignable. Le problème est gardé tel quel : l'agent reçoit
 * le détail, les champs en cause et les pistes de résolution du cœur.
 */
public class CoreProblem extends RuntimeException {

    private final int status;
    private final transient JsonNode problem;

    public CoreProblem(int status, JsonNode problem) {
        super("Le cœur a répondu " + status);
        this.status = status;
        this.problem = problem;
    }

    /** Le cœur ne répond pas (réseau, délai dépassé) : erreur passagère. */
    public static CoreProblem unavailable() {
        ObjectNode problem = JsonNodeFactory.instance.objectNode();
        problem.put("title", "Service indisponible");
        problem.put("status", 503);
        problem.put("code", "CORE_UNAVAILABLE");
        problem.put("retryable", true);
        problem.put("detail", "Le cœur de SkyRocket ne répond pas pour le moment.");
        return new CoreProblem(503, problem);
    }

    /** Réponse d'erreur qui n'est pas un problème lisible (passerelle intermédiaire, page HTML…). */
    public static CoreProblem unreadable(int status) {
        ObjectNode problem = JsonNodeFactory.instance.objectNode();
        problem.put("title", "Réponse inattendue");
        problem.put("status", status);
        problem.put("code", "CORE_UNEXPECTED_RESPONSE");
        problem.put("retryable", status >= 500);
        problem.put("detail", "Le cœur a répondu HTTP " + status + " sans détail lisible.");
        return new CoreProblem(status, problem);
    }

    public int status() {
        return status;
    }

    public JsonNode problem() {
        return problem;
    }

    /** Code d'erreur du cœur (par exemple VALIDATION_FAILED), vide s'il n'y en a pas. */
    public String code() {
        return problem.path("code").asString("");
    }

    /** Vrai si l'erreur est passagère : le cœur la dit relançable, ou il est en panne. */
    public boolean retryable() {
        return problem.path("retryable").asBoolean(false) || status >= 500 || status == 429;
    }
}
