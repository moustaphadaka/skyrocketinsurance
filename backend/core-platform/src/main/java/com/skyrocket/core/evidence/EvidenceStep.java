package com.skyrocket.core.evidence;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Étape enregistrée : rang dans le dossier, instant, code, auteur, contexte, documents, empreinte et cachet. */
public record EvidenceStep(
        int sequence,
        Instant occurredAt,
        String step,
        String actorName,
        String ip,
        String userAgent,
        List<EvidenceDocument> documents,
        Map<String, Object> details,
        String hash,
        String seal) {}
