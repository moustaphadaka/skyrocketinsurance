package com.skyrocket.core.messaging.internal;

import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.core.messaging.MessageProvider;
import com.skyrocket.core.messaging.MessageProviderException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Fournisseur de développement d'un canal : remet le message dans la {@link MemoryMessageBox}, sans rien envoyer.
 * {@link #failNext} simule une panne du fournisseur pour les essais de reprise et de bascule.
 */
public class MemoryProvider implements MessageProvider {

    private final MemoryMessageBox box;
    private final MessageChannel channel;
    private final AtomicInteger failures = new AtomicInteger();
    private volatile boolean permanent;

    public MemoryProvider(MemoryMessageBox box, MessageChannel channel) {
        this.box = box;
        this.channel = channel;
    }

    @Override
    public String name() {
        return "memory";
    }

    @Override
    public MessageChannel channel() {
        return channel;
    }

    /** Les {@code count} prochains envois échouent (0 : plus de panne), échec reprenable. */
    public void failNext(int count) {
        failNext(count, false);
    }

    /** Les {@code count} prochains envois échouent, définitivement si {@code permanent} (requête refusée). */
    public void failNext(int count, boolean permanent) {
        this.permanent = permanent;
        failures.set(Math.max(0, count));
    }

    @Override
    public ProviderReceipt send(Delivery delivery) {
        if (failures.getAndUpdate(left -> Math.max(0, left - 1)) > 0) {
            throw new MessageProviderException("Panne simulée du fournisseur " + channel + " de développement.",
                    permanent);
        }
        box.record(channel, delivery.recipient(), delivery.text());
        return new ProviderReceipt("memory-" + delivery.messageId());
    }
}
