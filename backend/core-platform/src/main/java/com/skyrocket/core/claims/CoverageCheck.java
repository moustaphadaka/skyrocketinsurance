package com.skyrocket.core.claims;

import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.Objects;

/** Une vérification automatique de la garantie, son résultat et son explication. */
public record CoverageCheck(CheckCode code, CheckOutcome outcome, LocalizedMessage message) {

    public CoverageCheck {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(message, "message");
    }
}
