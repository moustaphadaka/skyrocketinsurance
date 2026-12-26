package com.skyrocket.core.evidence;

import com.skyrocket.core.evidence.internal.EvidenceHashes;
import tools.jackson.databind.JsonNode;

/** Document présenté ou remis à une étape : nature, titre et empreinte SHA-256 (hexadécimal). */
public record EvidenceDocument(String kind, String title, String sha256) {

    /** Document dont l'empreinte est celle du JSON canonique (clés triées) de son contenu. */
    public static EvidenceDocument of(String kind, String title, JsonNode content) {
        return new EvidenceDocument(kind, title, EvidenceHashes.contentSha256(content));
    }
}
