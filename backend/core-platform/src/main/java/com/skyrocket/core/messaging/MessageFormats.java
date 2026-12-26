package com.skyrocket.core.messaging;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/** Mise en forme des valeurs dans le texte des messages, selon la langue du client. */
public final class MessageFormats {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private MessageFormats() {}

    /** Montant groupé par milliers : « 1 250 000 » en français, « 1,250,000 » en anglais ; décimales gardées. */
    public static String amount(BigDecimal value, String language) {
        String plain = value.stripTrailingZeros().toPlainString();
        boolean negative = plain.startsWith("-");
        String digits = negative ? plain.substring(1) : plain;
        int dot = digits.indexOf('.');
        String whole = dot < 0 ? digits : digits.substring(0, dot);
        String fraction = dot < 0 ? "" : digits.substring(dot + 1);
        boolean english = "en".equals(language);
        String separator = english ? "," : " ";
        StringBuilder grouped = new StringBuilder();
        for (int i = 0; i < whole.length(); i++) {
            if (i > 0 && (whole.length() - i) % 3 == 0) {
                grouped.append(separator);
            }
            grouped.append(whole.charAt(i));
        }
        if (!fraction.isEmpty()) {
            grouped.append(english ? "." : ",").append(fraction);
        }
        return (negative ? "-" : "") + grouped;
    }

    /** Jour au format jj/mm/aaaa, dans les deux langues (usage ouest-africain). */
    public static String date(LocalDate day, String language) {
        return day.format(DAY);
    }
}
