package com.skyrocket.core.messaging;

import com.skyrocket.core.messaging.internal.DevMessagesController;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.messaging.internal.MemoryProvider;
import com.skyrocket.core.messaging.internal.MessageDispatcher;
import com.skyrocket.core.messaging.internal.MessageRepository;
import com.skyrocket.core.messaging.internal.MessageStatusUpdates;
import com.skyrocket.core.messaging.internal.MessagingWebhookController;
import com.skyrocket.core.messaging.internal.OrangeSmsProvider;
import com.skyrocket.core.messaging.internal.WhatsAppCloudProvider;
import com.skyrocket.core.messaging.internal.ProviderCircuits;
import com.skyrocket.core.messaging.internal.QueuedMessages;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.client.RestClient;

/**
 * Fournisseurs des messages, un par canal : {@code skyrocket.messaging.sms.provider} ({@code orange} ou
 * {@code memory}) et {@code skyrocket.messaging.whatsapp.provider} ({@code cloud} ou {@code memory} : boîte de
 * développement servie sur {@code GET /dev/messages}) ; {@code skyrocket.messaging.provider} vaut pour les deux canaux quand ils ne sont pas
 * précisés. Sans fournisseur, le canal est indisponible (503).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(MessagingProperties.class)
public class MessagingConfiguration {

    static final String SMS_MEMORY = "'${skyrocket.messaging.sms.provider:${skyrocket.messaging.provider:none}}' == 'memory'";
    static final String WHATSAPP_MEMORY =
            "'${skyrocket.messaging.whatsapp.provider:${skyrocket.messaging.provider:none}}' == 'memory'";

    @Bean
    @ConditionalOnExpression(SMS_MEMORY + " or " + WHATSAPP_MEMORY)
    MemoryMessageBox memoryMessageBox() {
        return new MemoryMessageBox();
    }

    @Bean
    @ConditionalOnExpression(SMS_MEMORY + " or " + WHATSAPP_MEMORY)
    DevMessagesController devMessagesController(MemoryMessageBox box) {
        return new DevMessagesController(box);
    }

    @Bean
    @ConditionalOnExpression(SMS_MEMORY)
    MemoryProvider memorySmsProvider(MemoryMessageBox box) {
        return new MemoryProvider(box, MessageChannel.SMS);
    }

    @Bean
    @ConditionalOnExpression(WHATSAPP_MEMORY)
    MemoryProvider memoryWhatsAppProvider(MemoryMessageBox box) {
        return new MemoryProvider(box, MessageChannel.WHATSAPP);
    }

    /** SMS par l'API d'Orange : {@code skyrocket.messaging.sms.provider=orange}. */
    @Bean
    @ConditionalOnProperty(name = "skyrocket.messaging.sms.provider", havingValue = "orange")
    OrangeSmsProvider orangeSmsProvider(MessagingProperties properties) {
        MessagingProperties.Orange orange = properties.orange();
        return new OrangeSmsProvider(http(), new OrangeSmsProvider.Settings(orange.baseUrl(), orange.clientId(),
                orange.clientSecret(), orange.sender(), orange.senderName()), Clock.systemUTC());
    }

    /** WhatsApp par l'API WhatsApp Business Cloud : {@code skyrocket.messaging.whatsapp.provider=cloud}. */
    @Bean
    @ConditionalOnProperty(name = "skyrocket.messaging.whatsapp.provider", havingValue = "cloud")
    WhatsAppCloudProvider whatsAppCloudProvider(MessagingProperties properties, MessageTemplates templates) {
        MessagingProperties.WhatsApp whatsapp = properties.whatsapp();
        return new WhatsAppCloudProvider(http(), new WhatsAppCloudProvider.Settings(whatsapp.baseUrl(),
                whatsapp.apiVersion(), whatsapp.phoneNumberId(), whatsapp.accessToken()), templates);
    }

    /** Client HTTP des fournisseurs : connexion en 5 s, réponse en 10 s au plus. */
    private static RestClient.Builder http() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(client);
        requests.setReadTimeout(Duration.ofSeconds(10));
        return RestClient.builder().requestFactory(requests);
    }

    @Bean
    MessageStatusUpdates messageStatusUpdates(MessageRepository repository, MessageDispatcher dispatcher,
            PlatformTransactionManager transactions) {
        return new MessageStatusUpdates(repository, dispatcher, transactions);
    }

    @Bean
    MessagingWebhookController messagingWebhookController(MessagingProperties properties,
            MessageStatusUpdates updates) {
        return new MessagingWebhookController(properties, updates);
    }

    @Bean
    MessageTemplates messageTemplates() {
        return MessageTemplates.load();
    }

    @Bean
    ProviderCircuits providerCircuits() {
        return new ProviderCircuits();
    }

    @Bean
    MessageRepository messageRepository(JdbcClient jdbc) {
        return new MessageRepository(jdbc);
    }

    @Bean
    MessageHistory messageHistory(MessageRepository repository) {
        return new MessageHistory(repository);
    }

    @Bean
    MessageDispatcher messageDispatcher(MessageRepository repository, ObjectProvider<MessageProvider> providers,
            ProviderCircuits circuits, MessageTemplates templates, PlatformTransactionManager transactions) {
        return new MessageDispatcher(repository, providers.orderedStream().toList(), circuits, templates, transactions);
    }

    @Bean
    QueuedMessages queuedMessages(ObjectProvider<MessageProvider> providers, MessageRepository repository,
            MessageDispatcher dispatcher, MessageTemplates templates) {
        return new QueuedMessages(providers.orderedStream().toList(), repository, dispatcher, templates);
    }

    /** Reprise de la file toutes les {@code skyrocket.messaging.dispatcher.interval}. */
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(name = "skyrocket.messaging.dispatcher.enabled", havingValue = "true")
    static class DispatchSchedule implements SchedulingConfigurer {

        private final MessageDispatcher dispatcher;
        private final Duration interval;

        DispatchSchedule(MessageDispatcher dispatcher,
                @Value("${skyrocket.messaging.dispatcher.interval:PT5S}") Duration interval) {
            this.dispatcher = dispatcher;
            this.interval = interval;
        }

        @Override
        public void configureTasks(ScheduledTaskRegistrar registrar) {
            registrar.addFixedDelayTask(dispatcher::runOnce, interval);
        }
    }
}
