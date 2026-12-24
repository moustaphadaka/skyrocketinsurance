package com.skyrocket.core.billing;

import com.skyrocket.core.common.tenancy.TenantContext;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Interrogation de l'opérateur en secours des notifications perdues (§5.4) : chaque demande ouverte dont l'heure est
 * venue ({@code skyrocket.payments.poller.after} après sa création ou sa dernière interrogation) est relue chez
 * l'opérateur ; un paiement fait est confirmé, une demande échue sans paiement expire.
 */
@Component
public class PaymentPoller {

    private static final int BATCH = 100;
    private static final Logger LOG = LoggerFactory.getLogger(PaymentPoller.class);

    private final PaymentRequestRepository requests;
    private final PaymentNotifications notifications;
    private final MobileMoneyGateway gateway;
    private final PaymentProperties properties;
    private final TransactionTemplate transactions;

    PaymentPoller(PaymentRequestRepository requests, PaymentNotifications notifications, MobileMoneyGateway gateway,
            PaymentProperties properties, PlatformTransactionManager transactionManager) {
        this.requests = requests;
        this.notifications = notifications;
        this.gateway = gateway;
        this.properties = properties;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /** Interroge les demandes ouvertes dont l'heure est venue ; rend leur nombre. */
    public int poll() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        int polled = 0;
        for (PaymentRequestRepository.Lookup lookup : requests.dueLookups(now, BATCH)) {
            try {
                TenantContext.callAs(lookup.tenantId(), () -> transactions.execute(status -> {
                    requests.findForUpdate(lookup.requestId())
                            .filter(request -> request.status().open())
                            .ifPresent(request -> notifications.applyStatus(
                                    request, gateway.status(request.reference()), now));
                    return null;
                }));
            } catch (RuntimeException failure) {
                LOG.warn("Interrogation de la demande {} impossible : nouvel essai plus tard", lookup.reference(),
                        failure);
            }
            requests.scheduleNext(lookup.reference(), now.plus(properties.poller().after()));
            polled++;
        }
        return polled;
    }
}
