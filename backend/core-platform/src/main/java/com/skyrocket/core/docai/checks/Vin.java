package com.skyrocket.core.docai.checks;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Numéro de châssis (VIN, ISO 3779) : 17 caractères, chiffres et lettres sauf I, O et Q. Le chiffre de contrôle en
 * neuvième position n'est obligatoire qu'en Amérique du Nord : il n'est pas vérifié.
 */
public final class Vin {

    private static final Pattern STRUCTURE = Pattern.compile("[A-HJ-NPR-Z0-9]{17}");

    private Vin() {
    }

    /** Vrai si le numéro, en majuscules et sans espaces, a la structure d'un VIN. */
    public static boolean structureValid(String vin) {
        return vin != null && STRUCTURE.matcher(vin.replace(" ", "").toUpperCase(Locale.ROOT)).matches();
    }
}
