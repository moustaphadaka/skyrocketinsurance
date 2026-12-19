package com.skyrocket.kernel.error;

import java.util.List;
import java.util.Objects;

/** Erreur métier ou de validation, traduite en réponse RFC 9457 par la couche web. */
public class BusinessException extends RuntimeException {

    private final ErrorCode code;
    private final List<FieldViolation> violations;
    private final List<Remediation> remediation;

    public BusinessException(ErrorCode code, String detail) {
        this(code, detail, List.of(), List.of());
    }

    public BusinessException(
            ErrorCode code, String detail, List<FieldViolation> violations, List<Remediation> remediation) {
        super(detail);
        this.code = Objects.requireNonNull(code, "code");
        this.violations = List.copyOf(violations);
        this.remediation = List.copyOf(remediation);
    }

    public ErrorCode code() {
        return code;
    }

    public List<FieldViolation> violations() {
        return violations;
    }

    public List<Remediation> remediation() {
        return remediation;
    }
}
