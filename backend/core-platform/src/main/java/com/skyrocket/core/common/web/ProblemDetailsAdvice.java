package com.skyrocket.core.common.web;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Traduit toutes les erreurs en réponses RFC 9457 actionnables (§9.5) : erreurs métier, erreurs du
 * framework (routage, négociation, conversion de paramètres) et erreurs inattendues, ces dernières
 * sans divulguer leur cause.
 */
@RestControllerAdvice
public class ProblemDetailsAdvice extends ResponseEntityExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ProblemDetailsAdvice.class);

    private final ProblemFactory problems;

    public ProblemDetailsAdvice(ProblemFactory problems) {
        this.problems = problems;
    }

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<Object> business(BusinessException exception, HttpServletRequest request) {
        return problems.response(
                exception.code(),
                exception.getMessage(),
                exception.violations(),
                exception.remediation(),
                new HttpHeaders(),
                request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> unexpected(Exception exception, HttpServletRequest request) {
        String traceId = TraceIds.of(request);
        LOG.error("Erreur inattendue (trace {}) sur {}", traceId, request.getRequestURI(), exception);
        return problems.response(
                ErrorCode.INTERNAL_ERROR,
                "Une erreur inattendue s'est produite. Communiquez l'identifiant de trace au support.",
                List.of(),
                List.of(),
                new HttpHeaders(),
                request);
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception exception, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        HttpServletRequest servletRequest = ((NativeWebRequest) request).getNativeRequest(HttpServletRequest.class);
        ErrorCode code = ErrorCode.forStatus(status.value());
        String detail = exception instanceof ErrorResponse error ? error.getBody().getDetail() : null;
        return problems.response(code, detail, List.of(), List.of(), headers, servletRequest);
    }
}
