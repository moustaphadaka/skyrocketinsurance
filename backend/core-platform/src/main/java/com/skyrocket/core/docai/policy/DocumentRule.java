package com.skyrocket.core.docai.policy;

import com.skyrocket.core.docai.DocumentType;
import com.skyrocket.core.docai.checks.CheckCode;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * Règle d'une pièce dans une politique (§7.6) : obligatoire ou non, confiance minimale des champs obligatoires, côté
 * long minimal et netteté minimale de l'image, catégorie de permis exigée, contrôles et leur gravité (dans l'ordre de
 * {@link CheckCode}).
 */
public record DocumentRule(DocumentType type, boolean required, double minConfidence, int minLongSide,
        double minSharpness, String licenceCategory, Map<CheckCode, Severity> checks) {

    public DocumentRule {
        checks = checks.isEmpty() ? Map.of() : Collections.unmodifiableMap(new EnumMap<>(checks));
    }
}
