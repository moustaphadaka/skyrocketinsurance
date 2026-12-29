package com.skyrocket.gateway.tool;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import tools.jackson.databind.JsonNode;

/** Montants lisibles en français : « 1 685 000 GNF ». */
final class Amounts {

    private Amounts() {}

    /** Montant {@code {"amount": "1685000", "currency": "GNF"}}, ou vide s'il manque. */
    static String format(JsonNode amount) {
        if (amount == null || !amount.has("amount")) {
            return "";
        }
        DecimalFormatSymbols symbols = new DecimalFormatSymbols();
        symbols.setGroupingSeparator(' ');
        symbols.setDecimalSeparator(',');
        DecimalFormat format = new DecimalFormat("#,##0.##", symbols);
        String value = format.format(new BigDecimal(amount.path("amount").asString()));
        String currency = amount.path("currency").asString("");
        return currency.isEmpty() ? value : value + " " + currency;
    }
}
