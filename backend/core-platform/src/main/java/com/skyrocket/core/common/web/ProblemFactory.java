package com.skyrocket.core.common.web;

import com.skyrocket.core.common.ApiProperties;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import com.skyrocket.kernel.error.Remediation;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Construit les réponses d'erreur RFC 9457 de la plateforme, dans la langue de la requête. */
@Component
public class ProblemFactory {

    private final String problemBaseUri;
    private final ObjectMapper json;

    public ProblemFactory(ApiProperties properties, ObjectMapper json) {
        this.problemBaseUri = properties.problemBaseUri();
        this.json = json;
    }

    public ProblemBody body(
            ErrorCode code,
            LocalizedMessage detail,
            List<FieldViolation> violations,
            List<Remediation> remediation,
            HttpServletRequest request) {
        String language = Languages.resolve(request);
        return new ProblemBody(
                problemBaseUri + code.slug(),
                code.title(language),
                code.status(),
                detail == null ? null : detail.in(language),
                request.getRequestURI(),
                code.name(),
                code.retryable(),
                violations.stream()
                        .map(v -> new ProblemBody.Violation(v.pointer(), v.code(), v.message().in(language)))
                        .toList(),
                remediation.stream()
                        .map(r -> new ProblemBody.Step(r.action(), r.description().in(language), r.method(), r.href()))
                        .toList(),
                TraceIds.of(request),
                null);
    }

    public ResponseEntity<Object> response(
            ErrorCode code,
            LocalizedMessage detail,
            List<FieldViolation> violations,
            List<Remediation> remediation,
            HttpHeaders headers,
            HttpServletRequest request) {
        return ResponseEntity.status(code.status())
                .headers(headers)
                .header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request))
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(body(code, detail, violations, remediation, request));
    }

    /** Écrit l'erreur directement dans la réponse : pour les filtres, hors de Spring MVC. */
    public void write(BusinessException error, HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        var body = body(error.code(), error.detail(), error.violations(), error.remediation(), request);
        response.setStatus(error.code().status());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.setHeader(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request));
        json.writeValue(response.getOutputStream(), body);
    }
}
