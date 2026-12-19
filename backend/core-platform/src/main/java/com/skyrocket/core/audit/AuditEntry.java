package com.skyrocket.core.audit;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Entrée du journal d'audit, telle qu'enregistrée. */
public record AuditEntry(
        long sequence,
        Instant occurredAt,
        String action,
        String objectType,
        UUID objectId,
        String objectLabel,
        String actorSubject,
        String actorName,
        Map<String, Object> details,
        String hash) {}
