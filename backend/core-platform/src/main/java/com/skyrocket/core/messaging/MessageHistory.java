package com.skyrocket.core.messaging;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.messaging.internal.MessageRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Historique des messages envoyés à un client, du plus récent au plus ancien, dans le locataire courant. Le texte d'un
 * message sensible (code d'acceptation) est expurgé après l'envoi : il revient vide.
 */
public class MessageHistory {

    /** Message de l'historique ; {@code text} est null une fois expurgé. */
    public record Entry(
            UUID id,
            MessageChannel channel,
            String template,
            String purpose,
            UUID subjectId,
            MessageStatus status,
            String recipient,
            String text,
            Instant createdAt,
            Instant sentAt,
            Instant deliveredAt,
            Instant readAt,
            Instant failedAt,
            String error,
            UUID fallbackOf) {}

    private final MessageRepository repository;

    public MessageHistory(MessageRepository repository) {
        this.repository = repository;
    }

    /** Messages du client plus anciens que {@code before} (tous si null), {@code max} au plus. */
    public List<Entry> forParty(UUID partyId, UUID before, int max) {
        TenantContext.require();
        return repository.history(partyId, before, max);
    }
}
