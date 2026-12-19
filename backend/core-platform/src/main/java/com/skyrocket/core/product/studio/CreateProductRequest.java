package com.skyrocket.core.product.studio;

import com.skyrocket.core.product.LocalizedText;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import com.skyrocket.kernel.money.CurrencyCode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Demande de création d'un produit : sa première version {@code 1.0} s'ouvre en brouillon, avec une
 * définition qui ne contient que le nom.
 *
 * @param thirdPartyCarrier vrai (par défaut) si le risque est porté par un assureur tiers
 */
public record CreateProductRequest(
        String code,
        String lineOfBusiness,
        String jurisdiction,
        String currency,
        Name name,
        Boolean thirdPartyCarrier) {

    /** Nom commercial ; le français est obligatoire, vérifié par {@link #violations()}. */
    public record Name(String fr, String en) {}

    static final Pattern CODE = Pattern.compile("^[A-Z0-9][A-Z0-9-]{1,39}$");
    static final Pattern LINE_OF_BUSINESS = Pattern.compile("^[A-Z][A-Z_]{1,39}$");
    static final Pattern JURISDICTION = Pattern.compile("^[A-Z]{2}$");
    static final int MAX_NAME = 200;

    /** Erreurs de forme, dans l'ordre des champs ; vide si la demande est recevable. */
    List<FieldViolation> violations() {
        List<FieldViolation> violations = new ArrayList<>();
        matches(violations, "/code", code, CODE, "AUTO-PART-GN");
        matches(violations, "/lineOfBusiness", lineOfBusiness, LINE_OF_BUSINESS, "AUTOMOBILE");
        matches(violations, "/jurisdiction", jurisdiction, JURISDICTION, "GN");
        if (currency == null) {
            violations.add(required("/currency"));
        } else if (Arrays.stream(CurrencyCode.values()).noneMatch(value -> value.name().equals(currency))) {
            String allowed = String.join(", ", Arrays.stream(CurrencyCode.values()).map(Enum::name).toList());
            violations.add(new FieldViolation("/currency", "UNKNOWN_VALUE", LocalizedMessage.of(
                    "Devise inconnue : " + currency + " (attendu : " + allowed + ").",
                    "Unknown currency: " + currency + " (expected: " + allowed + ").")));
        }
        if (name == null) {
            violations.add(required("/name"));
        } else {
            if (name.fr() == null || name.fr().isBlank()) {
                violations.add(required("/name/fr"));
            } else if (name.fr().length() > MAX_NAME) {
                violations.add(tooLong("/name/fr"));
            }
            if (name.en() != null && name.en().length() > MAX_NAME) {
                violations.add(tooLong("/name/en"));
            }
        }
        return violations;
    }

    /** Nom d'une demande recevable. */
    LocalizedText localizedName() {
        return new LocalizedText(name.fr(), name.en() == null || name.en().isBlank() ? null : name.en());
    }

    boolean carriedByThirdParty() {
        return thirdPartyCarrier == null || thirdPartyCarrier;
    }

    private static void matches(List<FieldViolation> violations, String pointer, String value, Pattern pattern, String example) {
        if (value == null || value.isEmpty()) {
            violations.add(required(pointer));
        } else if (!pattern.matcher(value).matches()) {
            violations.add(new FieldViolation(pointer, "INVALID_FORMAT", LocalizedMessage.of(
                    "Format invalide : « " + value + " » (exemple : " + example + ").",
                    "Invalid format: \"" + value + "\" (example: " + example + ").")));
        }
    }

    private static FieldViolation required(String pointer) {
        return new FieldViolation(pointer, "REQUIRED", LocalizedMessage.of("Valeur obligatoire.", "Value required."));
    }

    private static FieldViolation tooLong(String pointer) {
        return new FieldViolation(pointer, "TOO_LONG", LocalizedMessage.of(
                "Au plus " + MAX_NAME + " caractères.", "At most " + MAX_NAME + " characters."));
    }
}
