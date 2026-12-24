package com.skyrocket.core.billing;

import com.skyrocket.core.billing.internal.SimulatorGateway;
import com.skyrocket.core.billing.internal.UnavailableGateway;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Passerelle de paiement ({@code skyrocket.payments.provider}) : {@code simulator} pour le développement et les tests ;
 * sans fournisseur, toute demande de paiement est refusée (503).
 */
@Configuration(proxyBeanMethods = false)
public class BillingConfiguration {

    @Bean
    @ConditionalOnProperty(name = "skyrocket.payments.provider", havingValue = "simulator")
    SimulatorGateway simulatorGateway() {
        return new SimulatorGateway();
    }

    @Bean
    @ConditionalOnMissingBean(MobileMoneyGateway.class)
    UnavailableGateway unavailableGateway() {
        return new UnavailableGateway();
    }
}
