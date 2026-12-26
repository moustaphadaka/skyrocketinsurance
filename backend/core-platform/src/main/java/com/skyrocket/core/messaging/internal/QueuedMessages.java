package com.skyrocket.core.messaging.internal;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.core.messaging.MessageProvider;
import com.skyrocket.core.messaging.OutboundMessage;
import com.skyrocket.core.messaging.OutboundMessages;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Envoi par la file : le message est enregistré et enfilé dans la transaction de l'appelant, puis remis au
 * répartiteur après sa validation (aussitôt sans transaction). Rien ne part si la transaction est annulée. 503
 * {@code MESSAGING_UNAVAILABLE} quand aucun fournisseur ne sert le canal (ni le SMS de repli d'un WhatsApp).
 */
public class QueuedMessages implements OutboundMessages {

    private static final Logger LOG = LoggerFactory.getLogger(QueuedMessages.class);

    private final Set<MessageChannel> channels = EnumSet.noneOf(MessageChannel.class);
    private final MessageRepository repository;
    private final MessageDispatcher dispatcher;

    public QueuedMessages(List<MessageProvider> providers, MessageRepository repository, MessageDispatcher dispatcher) {
        providers.forEach(provider -> channels.add(provider.channel()));
        this.repository = repository;
        this.dispatcher = dispatcher;
    }

    @Override
    public void send(OutboundMessage message) {
        if (!channels.contains(message.channel())
                && !(message.channel() == MessageChannel.WHATSAPP && channels.contains(MessageChannel.SMS))) {
            throw new BusinessException(ErrorCode.MESSAGING_UNAVAILABLE, LocalizedMessage.of(
                    "Aucun fournisseur " + message.channel() + " n'est configuré : le message n'a pas été envoyé.",
                    "No " + message.channel() + " provider is configured: the message was not sent."));
        }
        UUID tenant = TenantContext.require();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        UUID id = repository.insert(message, null, now);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatchQuietly(tenant, id);
                }
            });
        } else {
            dispatchQuietly(tenant, id);
        }
    }

    /** Premier envoi ; un échec reste en file pour le répartiteur et ne remonte jamais à l'appelant. */
    private void dispatchQuietly(UUID tenant, UUID id) {
        try {
            dispatcher.dispatch(tenant, id, Instant.now().truncatedTo(ChronoUnit.MICROS));
        } catch (RuntimeException error) {
            LOG.warn("Premier envoi du message {} interrompu, repris par la file : {}", id, error.getMessage());
        }
    }
}
