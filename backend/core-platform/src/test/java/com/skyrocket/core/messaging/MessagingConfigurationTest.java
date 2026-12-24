package com.skyrocket.core.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.skyrocket.core.messaging.internal.DevMessagesController;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class MessagingConfigurationTest {

    final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(MessagingConfiguration.class);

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
        });
        runner.withPropertyValues("skyrocket.messaging.provider=memory").run(context -> {
            assertThat(context.getBean(OutboundMessages.class)).isInstanceOf(MemoryMessageBox.class);
            assertThat(context).hasSingleBean(DevMessagesController.class);
        });
    }
}
