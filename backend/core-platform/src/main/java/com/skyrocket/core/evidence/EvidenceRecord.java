package com.skyrocket.core.evidence;

import com.skyrocket.core.common.security.Actor;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Étape à ajouter au dossier d'un objet : nature et identifiant de l'objet, libellé lisible, code de l'étape, auteur,
 * adresse IP et appareil de la requête, documents (avec leur empreinte) et détails.
 */
public record EvidenceRecord(
        String subjectType,
        UUID subjectId,
        String subjectLabel,
        String step,
        Actor actor,
        String ip,
        String userAgent,
        List<EvidenceDocument> documents,
        Map<String, Object> details) {

    public EvidenceRecord {
        documents = List.copyOf(documents);
        details = Map.copyOf(details);
    }
}
