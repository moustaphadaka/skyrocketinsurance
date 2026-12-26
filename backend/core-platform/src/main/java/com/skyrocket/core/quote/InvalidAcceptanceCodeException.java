package com.skyrocket.core.quote;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.List;

/**
 * 400 : code d'acceptation faux. L'essai est compté et reste compté : la transaction ne s'annule pas sur cette erreur.
 */
class InvalidAcceptanceCodeException extends BusinessException {

    InvalidAcceptanceCodeException(Quote quote, int attemptsLeft) {
        super(ErrorCode.VALIDATION_FAILED,
                LocalizedMessage.of("Le code saisi pour le devis " + quote.reference() + " est incorrect.",
                        "The code entered for quote " + quote.reference() + " is wrong."),
                List.of(new FieldViolation("/code", "INVALID_CODE", message(attemptsLeft))),
                List.of());
    }

    private static LocalizedMessage message(int attemptsLeft) {
        if (attemptsLeft <= 0) {
            return LocalizedMessage.of("Code incorrect : demandez un nouveau code.", "Wrong code: request a new code.");
        }
        return LocalizedMessage.of(
                "Code incorrect : encore " + attemptsLeft + (attemptsLeft > 1 ? " essais." : " essai."),
                "Wrong code: " + attemptsLeft + (attemptsLeft > 1 ? " attempts" : " attempt") + " left.");
    }
}
