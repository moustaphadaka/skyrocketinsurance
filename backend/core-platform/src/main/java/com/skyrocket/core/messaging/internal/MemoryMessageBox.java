package com.skyrocket.core.messaging.internal;

import com.skyrocket.core.messaging.MessageChannel;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Boîte de développement : garde les {@value #CAPACITY} derniers messages en mémoire, sans rien envoyer. Le texte
 * (qui peut contenir un code à usage unique) n'est jamais écrit dans les journaux.
 */
public class MemoryMessageBox {

    static final int CAPACITY = 200;

    private static final Logger LOG = LoggerFactory.getLogger(MemoryMessageBox.class);

    /** Message gardé : canal, destinataire, texte et instant. */
    public record StoredMessage(MessageChannel channel, String recipient, String text, Instant sentAt) {}

    private final Deque<StoredMessage> messages = new ArrayDeque<>();

    /** Garde le message remis par un fournisseur en mémoire. */
    public synchronized void record(MessageChannel channel, String recipient, String text) {
        if (messages.size() == CAPACITY) {
            messages.removeLast();
        }
        messages.addFirst(new StoredMessage(channel, recipient, text, Instant.now()));
        LOG.debug("Message {} gardé dans la boîte de développement pour {}", channel, recipient);
    }

    /** Messages d'un destinataire, du plus récent au plus ancien. */
    public synchronized List<StoredMessage> to(String recipient) {
        return messages.stream().filter(message -> message.recipient().equals(recipient)).toList();
    }
}
