package com.skyrocket.core.audit;

import com.skyrocket.core.audit.internal.AuditHashes;
import com.skyrocket.core.audit.internal.AuditRepository;
import com.skyrocket.core.audit.internal.AuditRepository.StoredEntry;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.common.web.CursorPage;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Journal d'audit du locataire courant (§8.6) : ajout d'entrées chaînées, lecture par objet,
 * vérification de l'intégrité de la chaîne.
 */
@Service
public class AuditTrail {

    private static final int VERIFICATION_BATCH = 500;
    private static final TypeReference<Map<String, Object>> DETAILS = new TypeReference<>() {};

    private final AuditRepository repository;
    private final ObjectMapper json;

    AuditTrail(AuditRepository repository, ObjectMapper json) {
        this.repository = repository;
        this.json = json;
    }

    /**
     * Journalise un fait dans la transaction de l'appelant : l'entrée n'existe que si le changement
     * qu'elle décrit est validé. Les ajouts d'un même locataire sont sérialisés par le verrou de la
     * tête de chaîne.
     *
     * @throws org.springframework.transaction.IllegalTransactionStateException hors transaction
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public AuditEntry record(AuditRecord record) {
        UUID tenant = TenantContext.require();
        AuditRepository.Head head = repository.lockHead(tenant);
        long sequence = head.sequence() + 1;
        // Horodatage pris sous le verrou, à la précision de PostgreSQL : l'ordre du temps suit la séquence.
        Instant occurredAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Actor actor = record.actor();
        String details = repository.normalizeJson(json.writeValueAsString(record.details()));
        String hash = AuditHashes.of(
                head.hash(),
                sequence,
                occurredAt,
                tenant,
                actor.subject(),
                actor.username(),
                record.action(),
                record.objectType(),
                record.objectId(),
                record.objectLabel(),
                details);
        StoredEntry entry = new StoredEntry(
                sequence,
                occurredAt,
                record.action(),
                record.objectType(),
                record.objectId(),
                record.objectLabel(),
                actor.subject(),
                actor.username(),
                details,
                head.hash(),
                hash);
        repository.append(tenant, entry);
        repository.moveHead(tenant, sequence, hash);
        return toEntry(entry);
    }

    /**
     * Entrées concernant un objet, dans l'ordre chronologique, après le curseur (une séquence) : au plus
     * {@link CursorPage.Request#fetchSize()} entrées, pour {@link CursorPage#of}.
     */
    @Transactional(readOnly = true)
    public List<AuditEntry> entriesFor(String objectType, UUID objectId, CursorPage.Request page) {
        Long after = page.afterAs(Long::valueOf);
        return repository.entriesFor(objectType, objectId, after == null ? 0 : after, page.fetchSize()).stream()
                .map(this::toEntry)
                .toList();
    }

    /**
     * Relit toute la chaîne du locataire courant, sur un instantané cohérent, et recalcule chaque
     * empreinte : une entrée modifiée, insérée ou supprimée, ou une tête de chaîne qui ne correspond plus
     * à la dernière entrée, rend la chaîne invalide.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AuditVerification verify() {
        UUID tenant = TenantContext.require();
        long checked = 0;
        Long firstInvalid = null;
        long lastSequence = 0;
        String lastHash = AuditHashes.GENESIS;
        List<StoredEntry> batch;
        do {
            batch = repository.entriesAfter(lastSequence, VERIFICATION_BATCH);
            for (StoredEntry entry : batch) {
                checked++;
                if (firstInvalid == null && !isValidSuccessor(entry, tenant, lastSequence, lastHash)) {
                    firstInvalid = lastSequence + 1;
                }
                lastSequence = entry.sequence();
                lastHash = entry.hash();
            }
        } while (batch.size() == VERIFICATION_BATCH);
        AuditRepository.Head head = repository.head(tenant).orElse(new AuditRepository.Head(0, AuditHashes.GENESIS));
        if (firstInvalid == null && (head.sequence() != lastSequence || !head.hash().equals(lastHash))) {
            // Dernières entrées supprimées : la tête de chaîne en garde la trace.
            firstInvalid = lastSequence + 1;
        }
        return new AuditVerification(firstInvalid == null, checked, firstInvalid);
    }

    private static boolean isValidSuccessor(StoredEntry entry, UUID tenant, long lastSequence, String lastHash) {
        return entry.sequence() == lastSequence + 1
                && entry.previousHash().equals(lastHash)
                && entry.hash().equals(AuditHashes.of(
                        entry.previousHash(),
                        entry.sequence(),
                        entry.occurredAt(),
                        tenant,
                        entry.actorSubject(),
                        entry.actorName(),
                        entry.action(),
                        entry.objectType(),
                        entry.objectId(),
                        entry.objectLabel(),
                        entry.details()));
    }

    private AuditEntry toEntry(StoredEntry entry) {
        return new AuditEntry(
                entry.sequence(),
                entry.occurredAt(),
                entry.action(),
                entry.objectType(),
                entry.objectId(),
                entry.objectLabel(),
                entry.actorSubject(),
                entry.actorName(),
                json.readValue(entry.details(), DETAILS),
                entry.hash());
    }
}
