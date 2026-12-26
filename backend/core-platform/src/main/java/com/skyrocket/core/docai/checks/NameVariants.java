package com.skyrocket.core.docai.checks;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Dictionnaire des variantes de noms (§7.5 n°4) : groupes de graphies d'un même nom, la première étant la forme
 * canonique (Diallo/Jallow, Bah/Ba, Mamadou/Mamadu…). Les graphies sont normalisées comme les noms comparés.
 */
public final class NameVariants {

    private static final String DEFAULTS = "/docai/name-variants.json";

    private final Map<String, String> canonical;

    private NameVariants(Map<String, String> canonical) {
        this.canonical = Map.copyOf(canonical);
    }

    /** Lit un dictionnaire JSON : tableau de groupes, chaque groupe un tableau de graphies non vide. */
    public static NameVariants load(InputStream json) {
        JsonNode root = JsonMapper.builder().build().readTree(json);
        if (!root.isArray()) {
            throw new IllegalArgumentException("Dictionnaire des variantes : un tableau de groupes est attendu.");
        }
        Map<String, String> canonical = new HashMap<>();
        for (JsonNode group : root) {
            if (!group.isArray() || group.isEmpty()) {
                throw new IllegalArgumentException("Dictionnaire des variantes : groupe vide ou mal formé.");
            }
            String form = NameMatcher.normalize(group.get(0).asString());
            for (JsonNode variant : group) {
                String spelling = NameMatcher.normalize(variant.asString());
                String previous = canonical.putIfAbsent(spelling, form);
                if (previous != null && !previous.equals(form)) {
                    throw new IllegalArgumentException(
                            "Dictionnaire des variantes : « " + spelling + " » figure dans deux groupes.");
                }
            }
        }
        return new NameVariants(canonical);
    }

    /** Dictionnaire livré avec l'application. */
    public static NameVariants defaults() {
        try (InputStream in = NameVariants.class.getResourceAsStream(DEFAULTS)) {
            if (in == null) {
                throw new IllegalStateException("Dictionnaire des variantes introuvable : " + DEFAULTS);
            }
            return load(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Forme canonique d'un mot normalisé ; le mot lui-même s'il n'a pas de variante. */
    public String canonical(String token) {
        return canonical.getOrDefault(token, token);
    }
}
