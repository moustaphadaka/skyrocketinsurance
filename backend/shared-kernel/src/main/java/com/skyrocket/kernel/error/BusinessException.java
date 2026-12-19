package com.skyrocket.kernel.error;

import java.util.List;
import java.util.Objects;

/**
 * Erreur métier ou de validation, traduite en réponse RFC 9457 par la couche web. Le message de
 * l'exception (journaux) est le texte français du détail.
 */
public class BusinessException extends RuntimeException {

    private final ErrorCode code;
    private final LocalizedMessage detail;
    private final List<FieldViolation> violations;
    private final List<Remediation> remediation;

    public BusinessException(ErrorCode code, LocalizedMessage detail) {
        this(code, detail, List.of(), List.of());
    }

    public BusinessException(
            ErrorCode code, LocalizedMessage detail, List<FieldViolation> violations, List<Remediation> remediation) {
        super(Objects.requireNonNull(detail, "detail").fr());
        this.code = Objects.requireNonNull(code, "code");
        this.detail = detail;
        this.violations = List.copyOf(violations);
        this.remediation = List.copyOf(remediation);
    }

    public ErrorCode code() {
        return code;
    }

    /** Détail lisible, en français et en anglais. */
    public LocalizedMessage detail() {
        return detail;
    }

    public List<FieldViolation> violations() {
        return violations;
    }

    public List<Remediation> remediation() {
        return remediation;
    }
}
