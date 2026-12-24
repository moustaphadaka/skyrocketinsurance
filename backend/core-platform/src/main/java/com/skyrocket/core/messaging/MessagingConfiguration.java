package com.skyrocket.core.messaging;

import com.skyrocket.core.messaging.internal.DevMessagesController;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.messaging.internal.UnavailableMessages;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Fournisseur des messages ({@code skyrocket.messaging.provider}) : {@code memory} garde les messages en mémoire et
 * les sert sur {@code GET /dev/messages} (développement et tests) ; sinon, l'envoi est refusé.
 */
@Configuration(proxyBeanMethods = false)
public class MessagingConfiguration {

    @Bean
    @ConditionalOnProperty(name = "skyrocket.messaging.provider", havingValue = "memory")
    MemoryMessageBox memoryMessageBox() {
        return new MemoryMessageBox();
    }

    @Bean
    @ConditionalOnProperty(name = "skyrocket.messaging.provider", havingValue = "memory")
    DevMessagesController devMessagesController(MemoryMessageBox box) {
        return new DevMessagesController(box);
    }

    @Bean
    @ConditionalOnMissingBean(OutboundMessages.class)
    UnavailableMessages unavailableMessages() {
        return new UnavailableMessages();
    }
}
