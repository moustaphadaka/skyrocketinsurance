package com.skyrocket.core.org;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Erreurs de forme d'une demande, dans l'ordre des champs, levées ensemble (400 VALIDATION_FAILED). */
final class Violations {

    static final Pattern CODE = Pattern.compile("^[A-Z0-9][A-Z0-9-]{1,31}$");

    private final List<FieldViolation> list = new ArrayList<>();

    boolean isEmpty() {
        return list.isEmpty();
    }

    Violations add(String pointer, String code, String fr, String en) {
        list.add(new FieldViolation(pointer, code, LocalizedMessage.of(fr, en)));
        return this;
    }

    Violations required(String pointer) {
        return add(pointer, "REQUIRED", "Champ obligatoire.", "Required field.");
    }

    /** Texte obligatoire d'au plus {@code max} caractères. */
    void text(String pointer, String value, int max) {
        if (value == null || value.isBlank()) {
            required(pointer);
        } else if (value.length() > max) {
            add(pointer, "TOO_LONG", "Au plus " + max + " caractères.", "At most " + max + " characters.");
        }
    }

    /** Valeur obligatoire au format donné ; vrai si elle est présente et bien formée. */
    boolean matches(String pointer, String value, Pattern pattern, String example) {
        if (value == null || value.isEmpty()) {
            required(pointer);
            return false;
        }
        if (!pattern.matcher(value).matches()) {
            add(pointer, "INVALID_FORMAT", "Format invalide : « " + value + " » (exemple : " + example + ").",
                    "Invalid format: \"" + value + "\" (example: " + example + ").");
            return false;
        }
        return true;
    }

    /** Valeur obligatoire parmi celles d'une énumération ; {@code null} si absente ou inconnue. */
    <E extends Enum<E>> E oneOf(String pointer, String value, Class<E> type) {
        if (value == null || value.isEmpty()) {
            required(pointer);
            return null;
        }
        for (E constant : type.getEnumConstants()) {
            if (constant.name().equals(value)) {
                return constant;
            }
        }
        String allowed = String.join(", ", java.util.Arrays.stream(type.getEnumConstants()).map(Enum::name).toList());
        add(pointer, "UNKNOWN_VALUE", "Valeur inconnue : " + value + " (attendu : " + allowed + ").",
                "Unknown value: " + value + " (expected: " + allowed + ").");
        return null;
    }

    void throwIfAny() {
        if (!list.isEmpty()) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    LocalizedMessage.of(
                            "La demande est invalide (" + list.size() + " erreur(s)) : voir errors.",
                            "The request is invalid (" + list.size() + " error(s)): see errors."),
                    List.copyOf(list),
                    List.of());
        }
    }

    static BusinessException notFound(String fr, String en) {
        return new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, LocalizedMessage.of(fr, en));
    }
}
