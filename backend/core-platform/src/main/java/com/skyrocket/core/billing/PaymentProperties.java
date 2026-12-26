package com.skyrocket.core.billing;

import java.math.BigDecimal;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Paiements mobile money ({@code skyrocket.payments}) : fournisseur ({@code none} ou {@code simulator}), validité d'une
 * demande (15 min), écart toléré sur l'horodatage des notifications (5 min), interrogation de statut planifiée
 * (désactivée par défaut ; toutes les minutes, pour les demandes en attente depuis 2 min) et simulateur (secret de
 * signature et adresse des notifications), caisse agence (plafond par session, devise).
 */
@ConfigurationProperties("skyrocket.payments")
public record PaymentProperties(
        String provider,
        Duration expiry,
        Duration notificationTolerance,
        Poller poller,
        Simulator simulator,
        Cash cash) {

    public PaymentProperties {
        provider = provider == null || provider.isBlank() ? "none" : provider;
        expiry = expiry == null ? Duration.ofMinutes(15) : expiry;
        notificationTolerance = notificationTolerance == null ? Duration.ofMinutes(5) : notificationTolerance;
        poller = poller == null ? new Poller(false, null, null) : poller;
        simulator = simulator == null ? new Simulator(null, null) : simulator;
        cash = cash == null ? new Cash(null, null) : cash;
    }

    public record Poller(boolean enabled, Duration interval, Duration after) {
        public Poller {
            interval = interval == null ? Duration.ofMinutes(1) : interval;
            after = after == null ? Duration.ofMinutes(2) : after;
        }
    }

    public record Simulator(String webhookSecret, String callbackUrl) {}

    /** Caisse agence : plafond des espèces encaissées par session (20 000 000 par défaut) et devise des sessions. */
    public record Cash(BigDecimal ceiling, String currency) {
        public Cash {
            ceiling = ceiling == null ? new BigDecimal("20000000") : ceiling;
            currency = currency == null || currency.isBlank() ? "GNF" : currency;
        }
    }
}
