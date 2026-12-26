package com.skyrocket.core.evidence;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.evidence.internal.EvidenceHashes;
import com.skyrocket.core.evidence.internal.EvidenceRepository;
import com.skyrocket.core.evidence.internal.EvidenceRepository.StoredStep;
import com.skyrocket.core.evidence.internal.EvidenceSeal;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Dossiers de preuve du locataire courant (§5.5, R4) : ajout d'étapes chaînées et cachetées, relecture d'un dossier
 * avec vérification de son intégrité (chaînage, empreintes, cachets, rangs continus).
 */
@Service
public class EvidenceFiles {

    private static final TypeReference<List<EvidenceDocument>> DOCUMENTS = new TypeReference<>() {};
    private static final TypeReference<Map<String, Object>> DETAILS = new TypeReference<>() {};

    private final EvidenceRepository repository;
    private final EvidenceSeal seal;
    private final ObjectMapper json;

    EvidenceFiles(EvidenceRepository repository, EvidenceProperties properties, ObjectMapper json) {
        this.repository = repository;
        this.seal = new EvidenceSeal(properties.sealKey());
        this.json = json;
    }

    /**
     * Ajoute une étape au dossier de l'objet, dans la transaction de l'appelant : elle n'existe que si le fait qu'elle
     * prouve est validé. Deux ajouts simultanés au même dossier : le second rend 409.
     *
     * @throws org.springframework.transaction.IllegalTransactionStateException hors transaction
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public EvidenceStep record(EvidenceRecord record) {
        UUID tenant = TenantContext.require();
        String keyId = seal.keyId();
        EvidenceRepository.Last last = repository.last(record.subjectType(), record.subjectId())
                .orElse(new EvidenceRepository.Last(0, EvidenceHashes.GENESIS));
        int sequence = last.sequence() + 1;
        Instant occurredAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        String documents = repository.normalizeJson(json.writeValueAsString(record.documents()));
        String details = repository.normalizeJson(json.writeValueAsString(record.details()));
        String hash = EvidenceHashes.of(last.hash(), tenant, record.subjectType(), record.subjectId(), sequence,
                occurredAt, record.step(), record.subjectLabel(), record.actor().subject(), record.actor().username(),
                record.ip(), record.userAgent(), documents, details);
        StoredStep stored = new StoredStep(tenant, record.subjectType(), record.subjectId(), sequence, occurredAt,
                record.step(), record.subjectLabel(), record.actor().subject(), record.actor().username(), record.ip(),
                record.userAgent(), documents, details, last.hash(), hash, seal.sign(hash), keyId);
        try {
            repository.append(stored);
        } catch (DuplicateKeyException concurrent) {
            throw new BusinessException(ErrorCode.RESOURCE_ALREADY_EXISTS, LocalizedMessage.of(
                    "Une autre étape vient d'être ajoutée à ce dossier de preuve : réessayez.",
                    "Another step was just added to this evidence file: try again."));
        }
        return view(stored);
    }

    /** Vrai si l'objet a au moins une étape dans son dossier. */
    @Transactional(readOnly = true)
    public boolean exists(String subjectType, UUID subjectId) {
        return repository.last(subjectType, subjectId).isPresent();
    }

    /** Dossier d'un objet (vide s'il n'existe pas), avec son intégrité recalculée. */
    @Transactional(readOnly = true)
    public EvidenceFile file(String subjectType, UUID subjectId) {
        EvidenceFile.SealKey key = new EvidenceFile.SealKey(EvidenceSeal.ALGORITHM, seal.keyId(), seal.publicKey());
        List<StoredStep> stored = repository.steps(subjectType, subjectId);
        return new EvidenceFile(subjectType, subjectId, stored.stream().map(this::view).toList(), integrity(stored),
                key);
    }

    private EvidenceIntegrity integrity(List<StoredStep> steps) {
        String previous = EvidenceHashes.GENESIS;
        int expected = 1;
        for (StoredStep step : steps) {
            if (step.sequence() != expected) {
                return EvidenceIntegrity.brokenAt(step.sequence(), "SEQUENCE_GAP");
            }
            String hash = EvidenceHashes.of(step.previousHash(), step.tenantId(), step.subjectType(), step.subjectId(),
                    step.sequence(), step.occurredAt(), step.step(), step.subjectLabel(), step.actorSubject(),
                    step.actorName(), step.ip(), step.userAgent(), step.documents(), step.details());
            if (!step.previousHash().equals(previous) || !hash.equals(step.hash())) {
                return EvidenceIntegrity.brokenAt(step.sequence(), "HASH_MISMATCH");
            }
            if (!step.sealKeyId().equals(seal.keyId())) {
                return EvidenceIntegrity.brokenAt(step.sequence(), "UNKNOWN_KEY");
            }
            if (!seal.verify(step.hash(), step.seal())) {
                return EvidenceIntegrity.brokenAt(step.sequence(), "SEAL_INVALID");
            }
            previous = step.hash();
            expected++;
        }
        return EvidenceIntegrity.VERIFIED;
    }

    private EvidenceStep view(StoredStep step) {
        return new EvidenceStep(step.sequence(), step.occurredAt(), step.step(), step.actorName(), step.ip(),
                step.userAgent(), json.readValue(step.documents(), DOCUMENTS), json.readValue(step.details(), DETAILS),
                step.hash(), step.seal());
    }
}
