package com.skyrocket.core.billing;

import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.task.TaskKind;
import com.skyrocket.core.task.Tasks;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;

/**
 * Retrait d'une demande de paiement active, à la demande de l'agent ou parce que son objet n'est plus dû (quittance
 * annulée) : l'opérateur la retire du téléphone du payeur s'il le peut, la tâche de validation d'un virement ou d'un
 * chèque se ferme.
 */
@Component
class PaymentWithdrawals {

    private static final Logger LOG = LoggerFactory.getLogger(PaymentWithdrawals.class);

    private final PaymentRequestRepository requests;
    private final MobileMoneyGateway gateway;
    private final Tasks tasks;
    private final AuditTrail audit;

    PaymentWithdrawals(PaymentRequestRepository requests, MobileMoneyGateway gateway, Tasks tasks, AuditTrail audit) {
        this.requests = requests;
        this.gateway = gateway;
        this.tasks = tasks;
        this.audit = audit;
    }

    /** Annule la demande active {@code current}, dans la transaction de l'appelant. */
    PaymentRequest withdraw(PaymentRequest current, Actor actor, Instant at) {
        if (current.mobile()) {
            try {
                gateway.cancel(current.reference());
            } catch (PaymentGatewayException failure) {
                // Annulation chez l'opérateur au mieux : une confirmation tardive deviendra une anomalie à traiter.
                LOG.warn("Demande de paiement {} : annulation chez {} impossible", current.reference(),
                        gateway.provider(), failure);
            }
        }
        PaymentRequest cancelled;
        try {
            cancelled = requests.update(current.cancelled(at, actor.username()), current.version());
        } catch (OptimisticLockingFailureException concurrent) {
            throw new BusinessException(ErrorCode.PRECONDITION_FAILED, LocalizedMessage.of(
                    "La demande " + current.reference() + " a été modifiée entre-temps : relisez-la.",
                    "Request " + current.reference() + " changed in the meantime: read it again."));
        }
        if (current.declared()) {
            tasks.closeFor(PaymentService.OBJECT_TYPE, current.id(), Set.of(TaskKind.PAYMENT_VALIDATION), "WITHDRAWN",
                    actor);
        }
        audit.record(new AuditRecord("payment.cancelled", PaymentService.OBJECT_TYPE, cancelled.id(),
                cancelled.reference(), actor, Map.of()));
        return cancelled;
    }
}
