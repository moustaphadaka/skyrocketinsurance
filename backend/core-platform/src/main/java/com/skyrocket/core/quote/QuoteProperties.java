package com.skyrocket.core.quote;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Validité d'un devis émis, en jours calendaires ({@code skyrocket.quotes.validity-days}, 30 par défaut). */
@ConfigurationProperties("skyrocket.quotes")
record QuoteProperties(Integer validityDays) {

    QuoteProperties {
        validityDays = validityDays == null ? 30 : validityDays;
    }
}
