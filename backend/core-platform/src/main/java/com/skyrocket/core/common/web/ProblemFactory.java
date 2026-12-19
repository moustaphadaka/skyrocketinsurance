package com.skyrocket.core.common.web;

import com.skyrocket.core.common.ApiProperties;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.Remediation;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

/** Construit les réponses d'erreur RFC 9457 de la plateforme. */
@Component
public class ProblemFactory {

    private final String problemBaseUri;

    public ProblemFactory(ApiProperties properties) {
        this.problemBaseUri = properties.problemBaseUri();
    }

    public ProblemBody body(
            ErrorCode code,
            String detail,
            List<FieldViolation> violations,
            List<Remediation> remediation,
            HttpServletRequest request) {
        return new ProblemBody(
                problemBaseUri + code.slug(),
                code.title(Languages.resolve(request)),
                code.status(),
                detail,
                request.getRequestURI(),
                code.name(),
                code.retryable(),
                List.copyOf(violations),
                remediation.stream()
                        .map(r -> new ProblemBody.Step(r.action(), r.description(), r.method(), r.href()))
                        .toList(),
                TraceIds.of(request));
    }

    public ResponseEntity<Object> response(
            ErrorCode code,
            String detail,
            List<FieldViolation> violations,
            List<Remediation> remediation,
            HttpHeaders headers,
            HttpServletRequest request) {
        return ResponseEntity.status(code.status())
                .headers(headers)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(body(code, detail, violations, remediation, request));
    }
}
