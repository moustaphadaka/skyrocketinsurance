package com.skyrocket.core.party;

import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Numéros de téléphone au format E.164 : {@code +} suivi de 8 à 15 chiffres. Un numéro national saisi sans
 * indicatif reçoit celui du pays par défaut quand il a la forme d'un numéro de ce pays (Guinée : 9 chiffres
 * commençant par 6).
 */
public final class PhoneNumbers {

    /** Pays des numéros saisis sans indicatif (P0 : Guinée). */
    public static final String DEFAULT_COUNTRY = "GN";

    private static final Pattern SEPARATORS = Pattern.compile("[\\s().\\-/]");
    private static final Pattern DIGITS = Pattern.compile("\\d+");
    private static final Pattern E164 = Pattern.compile("^\\+[1-9]\\d{7,14}$");

    /** Indicatif et forme du numéro national, par pays. */
    private static final Map<String, National> NATIONAL = Map.of(
            "GN", new National("224", Pattern.compile("^6\\d{8}$")),
            "SN", new National("221", Pattern.compile("^[37]\\d{8}$")),
            "CI", new National("225", Pattern.compile("^0\\d{9}$")));

    private record National(String code, Pattern form) {}

    private PhoneNumbers() {}

    /** Numéro E.164, ou vide si la saisie n'est pas un numéro. */
    public static Optional<String> normalize(String raw, String defaultCountry) {
        if (raw == null) {
            return Optional.empty();
        }
        String compact = SEPARATORS.matcher(raw.strip()).replaceAll("");
        String candidate;
        if (compact.startsWith("+")) {
            candidate = compact;
        } else if (compact.startsWith("00")) {
            candidate = "+" + compact.substring(2);
        } else {
            National national = NATIONAL.get(defaultCountry);
            if (national == null || !DIGITS.matcher(compact).matches() || !national.form().matcher(compact).matches()) {
                return Optional.empty();
            }
            candidate = "+" + national.code() + compact;
        }
        return E164.matcher(candidate).matches() ? Optional.of(candidate) : Optional.empty();
    }
}
