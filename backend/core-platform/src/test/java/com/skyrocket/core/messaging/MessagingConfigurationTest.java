package com.skyrocket.core.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.skyrocket.core.messaging.internal.DevMessagesController;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.messaging.internal.MemoryProvider;
import com.skyrocket.core.messaging.internal.QueuedMessages;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

class MessagingConfigurationTest {

    final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(MessagingConfiguration.class)
            .withBean(JdbcClient.class, () -> mock(JdbcClient.class))
            .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class));

    static final OutboundMessage CODE = new OutboundMessage(
            MessageChannel.SMS, "+224621000012", "Votre code", "QUOTE_ACCEPTANCE", UUID.randomUUID());

    @Test
    void sans_fournisseur_l_envoi_est_indisponible() {
        runner.run(context -> {
            OutboundMessages messages = context.getBean(OutboundMessages.class);
            assertThatThrownBy(() -> messages.send(CODE))
                    .isInstanceOfSatisfying(BusinessException.class,
                            refused -> assertThat(refused.code()).isEqualTo(ErrorCode.MESSAGING_UNAVAILABLE));
        });
    }

    @Test
    void la_boite_de_developpement_n_existe_qu_avec_memory() {
        runner.run(context -> {
            assertThat(context).doesNotHaveBean(MemoryMessageBox.class);
            assertThat(context).doesNotHaveBean(DevMessagesController.class);
            assertThat(context).doesNotHaveBean(MemoryProvider.class);
        });
        runner.withPropertyValues("skyrocket.messaging.provider=memory").run(context -> {
            assertThat(context.getBean(OutboundMessages.class)).isInstanceOf(QueuedMessages.class);
            assertThat(context.getBeansOfType(MemoryProvider.class).values())
                    .extracting(MemoryProvider::channel)
                    .containsExactlyInAnyOrder(MessageChannel.SMS, MessageChannel.WHATSAPP);
            assertThat(context).hasSingleBean(MemoryMessageBox.class);
            assertThat(context).hasSingleBean(DevMessagesController.class);
        });
    }

    @Test
    void un_canal_se_configure_seul() {
        runner.withPropertyValues("skyrocket.messaging.sms.provider=memory").run(context -> {
            assertThat(context.getBeansOfType(MemoryProvider.class).values())
                    .extracting(MemoryProvider::channel)
                    .containsExactly(MessageChannel.SMS);
        });
        runner.withPropertyValues("skyrocket.messaging.provider=memory", "skyrocket.messaging.whatsapp.provider=none")
                .run(context -> assertThat(context.getBeansOfType(MemoryProvider.class).values())
                        .extracting(MemoryProvider::channel)
                        .containsExactly(MessageChannel.SMS));
    }
}
