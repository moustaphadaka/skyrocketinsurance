package com.skyrocket.core.messaging.internal;

import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.core.messaging.OutboundMessage;
import com.skyrocket.core.messaging.OutboundMessages;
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
public class MemoryMessageBox implements OutboundMessages {

    static final int CAPACITY = 200;

    private static final Logger LOG = LoggerFactory.getLogger(MemoryMessageBox.class);

    /** Message gardé : canal, destinataire, texte et instant. */
    public record StoredMessage(MessageChannel channel, String recipient, String text, Instant sentAt) {}

    private final Deque<StoredMessage> messages = new ArrayDeque<>();

    @Override
    public synchronized void send(OutboundMessage message) {
        if (messages.size() == CAPACITY) {
            messages.removeLast();
        }
        messages.addFirst(new StoredMessage(message.channel(), message.recipient(), message.text(), Instant.now()));
        LOG.debug("Message {} ({}) gardé dans la boîte de développement pour {}", message.channel(),
                message.purpose(), message.recipient());
    }

    /** Messages d'un destinataire, du plus récent au plus ancien. */
    public synchronized List<StoredMessage> to(String recipient) {
        return messages.stream().filter(message -> message.recipient().equals(recipient)).toList();
    }
}
