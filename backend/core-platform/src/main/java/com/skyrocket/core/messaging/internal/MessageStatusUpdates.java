package com.skyrocket.core.messaging.internal;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.messaging.MessageStatus;
import java.time.Instant;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Accusés des fournisseurs : retrouve le message par la référence du fournisseur, puis fait avancer son état dans
 * son locataire ; un WhatsApp signalé en échec bascule en SMS. Une référence inconnue est ignorée.
 */
public class MessageStatusUpdates {

    private static final Logger LOG = LoggerFactory.getLogger(MessageStatusUpdates.class);

    private final MessageRepository repository;
    private final MessageDispatcher dispatcher;
    private final TransactionTemplate tx;

    public MessageStatusUpdates(MessageRepository repository, MessageDispatcher dispatcher,
            PlatformTransactionManager transactions) {
        this.repository = repository;
        this.dispatcher = dispatcher;
        this.tx = new TransactionTemplate(transactions);
    }

    /** Applique l'accusé {@code status} du fournisseur {@code provider} pour sa référence {@code reference}. */
    public void apply(String provider, String reference, MessageStatus status, Instant at, String error) {
        Optional<MessageRepository.Reference> found = repository.reference(provider, reference);
        if (found.isEmpty()) {
            LOG.debug("Accusé {} de {} pour une référence inconnue, ignoré", status, provider);
            return;
        }
        MessageRepository.Reference message = found.get();
        TenantContext.callAs(message.tenantId(), () -> {
            if (status == MessageStatus.FAILED) {
                dispatcher.failedAfterSending(message.messageId(), error, at);
            } else {
                tx.executeWithoutResult(transaction -> repository.advance(message.messageId(), status, at, error));
            }
            return null;
        });
    }
}
