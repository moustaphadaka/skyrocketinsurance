package com.skyrocket.core.document;

import java.time.Instant;
import java.util.UUID;

/** Document stocké, sans ses octets : objet auquel il se rattache, type, fichier, taille et empreinte SHA-256. */
public record StoredDocument(
        UUID id,
        String subjectType,
        UUID subjectId,
        String kind,
        String fileName,
        String mediaType,
        int size,
        String sha256,
        Instant createdAt,
        String createdBy) {}
