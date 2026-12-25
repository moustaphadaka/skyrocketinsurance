package com.skyrocket.core.docai.checks;

import com.skyrocket.kernel.error.LocalizedMessage;

/** Résultat d'un contrôle : réussi (sans message), échoué ou incertain (avec la consigne ou l'explication). */
public record CheckResult(CheckCode code, Outcome outcome, LocalizedMessage message) {

    public enum Outcome {
        PASSED,
        FAILED,
        UNCERTAIN
    }

    static CheckResult passed(CheckCode code) {
        return new CheckResult(code, Outcome.PASSED, null);
    }

    static CheckResult failed(CheckCode code, LocalizedMessage message) {
        return new CheckResult(code, Outcome.FAILED, message);
    }

    static CheckResult uncertain(CheckCode code, LocalizedMessage message) {
        return new CheckResult(code, Outcome.UNCERTAIN, message);
    }
}
