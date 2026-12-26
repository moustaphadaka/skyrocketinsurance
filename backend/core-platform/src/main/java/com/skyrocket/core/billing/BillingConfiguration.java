package com.skyrocket.core.billing;

import com.skyrocket.core.billing.internal.DevPaymentsController;
import com.skyrocket.core.billing.internal.SimulatorGateway;
import com.skyrocket.core.billing.internal.UnavailableGateway;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/**
 * Passerelle de paiement ({@code skyrocket.payments.provider}) : {@code simulator} pour le développement et les tests,
 * avec le téléphone du payeur simulé sur {@code /dev/payments} ; sans fournisseur, toute demande de paiement est
 * refusée (503). L'interrogation planifiée ne tourne qu'avec {@code skyrocket.payments.poller.enabled=true}.
 */
@Configuration(proxyBeanMethods = false)
public class BillingConfiguration {

    @Bean
    @ConditionalOnProperty(name = "skyrocket.payments.provider", havingValue = "simulator")
    SimulatorGateway simulatorGateway(PaymentProperties properties) {
        return new SimulatorGateway(properties);
    }

    @Bean
    @ConditionalOnProperty(name = "skyrocket.payments.provider", havingValue = "simulator")
    DevPaymentsController devPaymentsController(SimulatorGateway simulator, PaymentNotifications notifications) {
        return new DevPaymentsController(simulator, notifications);
    }

    @Bean
    @ConditionalOnMissingBean(MobileMoneyGateway.class)
    UnavailableGateway unavailableGateway() {
        return new UnavailableGateway();
    }

    /** Interrogation de l'opérateur toutes les {@code skyrocket.payments.poller.interval}. */
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(name = "skyrocket.payments.poller.enabled", havingValue = "true")
    static class PollerSchedule implements SchedulingConfigurer {

        private final PaymentPoller poller;
        private final PaymentProperties properties;

        PollerSchedule(PaymentPoller poller, PaymentProperties properties) {
            this.poller = poller;
            this.properties = properties;
        }

        @Override
        public void configureTasks(ScheduledTaskRegistrar registrar) {
            registrar.addFixedDelayTask(poller::poll, properties.poller().interval());
        }
    }
}
