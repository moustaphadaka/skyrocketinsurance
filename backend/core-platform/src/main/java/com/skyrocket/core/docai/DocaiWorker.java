package com.skyrocket.core.docai;

import com.skyrocket.core.common.tenancy.TenantContext;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Worker de l'IA documentaire : réserve les pièces de la file dont l'heure est venue (tous locataires) et les traite
 * chacune dans son locataire. Planifié toutes les {@code skyrocket.docai.worker.interval} si
 * {@code skyrocket.docai.worker.enabled=true}.
 */
@Component
public class DocaiWorker {

    private static final Logger LOG = LoggerFactory.getLogger(DocaiWorker.class);
    static final int BATCH = 20;
    /** Durée de réservation d'une pièce : au-delà, une pièce non traitée (worker arrêté) revient dans la file. */
    static final Duration LEASE = Duration.ofMinutes(5);

    private final PieceRepository repository;
    private final PieceProcessor processor;

    DocaiWorker(PieceRepository repository, PieceProcessor processor) {
        this.repository = repository;
        this.processor = processor;
    }

    /** Traite les pièces dont l'heure est venue ; rend leur nombre. */
    public int runOnce() {
        return runOnce(Instant.now().truncatedTo(ChronoUnit.MICROS));
    }

    int runOnce(Instant now) {
        int processed = 0;
        for (PieceRepository.Due due : repository.claimDue(now, now.plus(LEASE), BATCH)) {
            try {
                TenantContext.callAs(due.tenantId(), () -> {
                    processor.process(due, now);
                    return null;
                });
            } catch (RuntimeException failure) {
                LOG.warn("Traitement de la pièce {} impossible : nouvel essai plus tard", due.pieceId(), failure);
                try {
                    TenantContext.callAs(due.tenantId(), () -> {
                        processor.failed(due, now);
                        return null;
                    });
                } catch (RuntimeException again) {
                    LOG.warn("Pièce {} laissée à la réservation : elle reviendra dans la file", due.pieceId(), again);
                }
            }
            processed++;
        }
        return processed;
    }
}
