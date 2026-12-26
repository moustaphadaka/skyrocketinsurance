package com.skyrocket.core.messaging.internal;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.core.messaging.MessageProvider;
import com.skyrocket.core.messaging.MessageProviderException;
import com.skyrocket.core.messaging.MessageStatus;
import com.skyrocket.core.messaging.MessageTemplates;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Répartiteur de la file d'envoi : prend un message dû sous bail, l'envoie par le fournisseur de son canal hors
 * transaction, puis enregistre le résultat. Un échec est repris à 30 s × 2ⁿ, jusqu'à {@value #MAX_ATTEMPTS} essais ;
 * un WhatsApp en échec définitif, sans fournisseur ou derrière un disjoncteur ouvert est remplacé par un SMS.
 * {@link #runOnce()} reprend la file pour tous les locataires.
 */
public class MessageDispatcher {

    static final int MAX_ATTEMPTS = 5;
    static final Duration FIRST_RETRY = Duration.ofSeconds(30);
    static final Duration LEASE = Duration.ofMinutes(2);
    private static final int BATCH = 50;
    private static final int ERROR_MAX = 500;
    private static final Logger LOG = LoggerFactory.getLogger(MessageDispatcher.class);

    private final MessageRepository repository;
    private final Map<MessageChannel, MessageProvider> providers = new EnumMap<>(MessageChannel.class);
    private final ProviderCircuits circuits;
    private final MessageTemplates templates;
    private final TransactionTemplate tx;
    private final Clock clock = Clock.systemUTC();

    public MessageDispatcher(MessageRepository repository, List<MessageProvider> providers, ProviderCircuits circuits,
            MessageTemplates templates, PlatformTransactionManager transactions) {
        this.repository = repository;
        providers.forEach(provider -> this.providers.put(provider.channel(), provider));
        this.circuits = circuits;
        this.templates = templates;
        this.tx = new TransactionTemplate(transactions);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Reprend les messages dus maintenant ; rend leur nombre. */
    public int runOnce() {
        return runOnce(clock.instant().truncatedTo(ChronoUnit.MICROS));
    }

    /** Reprend les messages dus à {@code now} ; rend leur nombre. */
    public int runOnce(Instant now) {
        List<MessageRepository.Due> due = repository.due(now, BATCH);
        for (MessageRepository.Due message : due) {
            try {
                dispatch(message.tenantId(), message.messageId(), now);
            } catch (RuntimeException error) {
                LOG.warn("Envoi du message {} interrompu : {}", message.messageId(), error.getMessage());
            }
        }
        return due.size();
    }

    /** Envoie le message de ce locataire s'il est dû et libre. */
    public void dispatch(UUID tenantId, UUID messageId, Instant now) {
        TenantContext.callAs(tenantId, () -> {
            attempt(messageId, now);
            return null;
        });
    }

    private void attempt(UUID id, Instant now) {
        Optional<MessageRepository.Stored> leased = tx.execute(status ->
                repository.lease(id, now, now.plus(LEASE)) ? repository.find(id) : Optional.empty());
        if (leased == null || leased.isEmpty()) {
            return;
        }
        MessageRepository.Stored message = leased.get();
        MessageProvider provider = providers.get(message.channel());
        String circuit = provider == null ? null : circuit(provider);
        if (provider == null || circuits.isOpen(circuit, now)) {
            String reason = provider == null ? "Aucun fournisseur " + message.channel() + " configuré."
                    : "Fournisseur " + provider.name() + " indisponible (disjoncteur ouvert).";
            if (canFallBack(message)) {
                fallBack(message, message.attempts(), reason, now);
            } else {
                Instant next = provider == null ? now.plus(FIRST_RETRY) : circuits.reopensAt(circuit, now);
                tx.executeWithoutResult(status -> repository.postpone(id, next));
            }
            return;
        }
        int attempts = message.attempts() + 1;
        boolean redact = sensitive(message);
        MessageRepository.NewMessage content = message.message();
        try {
            MessageProvider.ProviderReceipt receipt = provider.send(new MessageProvider.Delivery(id, content.recipient(),
                    content.text(), content.template(), content.language(), content.params()));
            circuits.success(circuit);
            tx.executeWithoutResult(status ->
                    repository.sent(id, provider.name(), receipt.reference(), attempts, now, redact));
        } catch (RuntimeException failure) {
            boolean permanent = failure instanceof MessageProviderException refused && refused.permanent();
            if (!permanent) {
                circuits.failure(circuit, now);
            }
            String error = error(failure);
            LOG.info("Envoi {} du message {} en échec (essai {}{}) : {}", message.channel(), id, attempts,
                    permanent ? ", définitif" : "", error);
            if (!permanent && attempts < MAX_ATTEMPTS) {
                Instant next = now.plus(FIRST_RETRY.multipliedBy(1L << (attempts - 1)));
                tx.executeWithoutResult(status -> repository.retry(id, attempts, next, error));
            } else if (canFallBack(message)) {
                fallBack(message, attempts, error, now);
            } else {
                tx.executeWithoutResult(status ->
                        repository.close(id, MessageStatus.FAILED, attempts, error, now, redact));
            }
        }
    }

    /**
     * Échec signalé par le fournisseur après l'acceptation (accusé « failed ») : un WhatsApp non sensible est
     * remplacé par un SMS envoyé aussitôt ; sinon le message passe en échec. Sans effet si le message n'est plus
     * « envoyé ». Appelé dans le locataire du message.
     */
    public void failedAfterSending(UUID id, String error, Instant at) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        UUID sms = tx.execute(status -> {
            Optional<MessageRepository.Stored> found = repository.findForUpdate(id);
            if (found.isEmpty() || found.get().status() != MessageStatus.SENT) {
                return null;
            }
            MessageRepository.Stored message = found.get();
            if (!canFallBack(message) || sensitive(message)) {
                repository.advance(id, MessageStatus.FAILED, at, error);
                return null;
            }
            repository.close(id, MessageStatus.FALLBACK, message.attempts(), error, at, false);
            return repository.insert(message.message().on(MessageChannel.SMS), id, now);
        });
        if (sms != null) {
            attempt(sms, now);
        }
    }

    /** Modèle sensible (code à usage unique) : texte et paramètres expurgés dès que le message quitte la file. */
    private boolean sensitive(MessageRepository.Stored message) {
        String template = message.message().template();
        return template != null && templates.codes().contains(template) && templates.template(template).sensitive();
    }

    private boolean canFallBack(MessageRepository.Stored message) {
        return message.channel() == MessageChannel.WHATSAPP && providers.containsKey(MessageChannel.SMS);
    }

    /** Clôt le WhatsApp ({@code FALLBACK}) et enfile le même texte par SMS, envoyé aussitôt. */
    private void fallBack(MessageRepository.Stored message, int attempts, String reason, Instant now) {
        UUID sms = tx.execute(status -> {
            repository.close(message.id(), MessageStatus.FALLBACK, attempts, reason, now, sensitive(message));
            return repository.insert(message.message().on(MessageChannel.SMS), message.id(), now);
        });
        attempt(sms, now);
    }

    private static String circuit(MessageProvider provider) {
        return provider.name() + ":" + provider.channel();
    }

    private static String error(RuntimeException failure) {
        String message = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
        return message.length() <= ERROR_MAX ? message : message.substring(0, ERROR_MAX);
    }
}
