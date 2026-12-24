package com.skyrocket.core.common.web;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import com.skyrocket.kernel.error.TooManyRequestsException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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

    private static final LocalizedMessage UNEXPECTED = LocalizedMessage.of(
            "Une erreur inattendue s'est produite. Communiquez l'identifiant de trace au support.",
            "An unexpected error occurred. Give the trace identifier to support.");

    private final ProblemFactory problems;

    public ProblemDetailsAdvice(ProblemFactory problems) {
        this.problems = problems;
    }

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<Object> business(BusinessException exception, HttpServletRequest request) {
        return problems.response(
                exception.code(),
                exception.detail(),
                exception.violations(),
                exception.remediation(),
                new HttpHeaders(),
                request);
    }

    /** 429 : en-tête {@code Retry-After} et {@code retryAfterSeconds} dans le problème. */
    @ExceptionHandler(TooManyRequestsException.class)
    ResponseEntity<Object> tooMany(TooManyRequestsException exception, HttpServletRequest request) {
        ProblemBody body = problems.body(exception.code(), exception.detail(), exception.violations(),
                exception.remediation(), request).withRetryAfter(exception.retryAfterSeconds());
        return ResponseEntity.status(exception.code().status())
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(exception.retryAfterSeconds()))
                .header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request))
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(body);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> unexpected(Exception exception, HttpServletRequest request) {
        String traceId = TraceIds.of(request);
        LOG.error("Erreur inattendue (trace {}) sur {}", traceId, request.getRequestURI(), exception);
        return problems.response(
                ErrorCode.INTERNAL_ERROR,
                UNEXPECTED,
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
        return problems.response(code, frameworkDetail(code), List.of(), List.of(), headers, servletRequest);
    }

    /**
     * Détail d'une erreur levée par le framework (routage, négociation de contenu, lecture de la requête),
     * dont le message d'origine n'existe qu'en anglais.
     */
    private static LocalizedMessage frameworkDetail(ErrorCode code) {
        return switch (code) {
            case RESOURCE_NOT_FOUND -> LocalizedMessage.of(
                    "Aucune ressource ne correspond à cette adresse.", "No resource matches this address.");
            case METHOD_NOT_ALLOWED -> LocalizedMessage.of(
                    "Cette méthode HTTP n'est pas prise en charge par la ressource ; l'en-tête Allow donne celles qui le sont.",
                    "This HTTP method is not supported by the resource; the Allow header lists the supported ones.");
            case NOT_ACCEPTABLE -> LocalizedMessage.of(
                    "Le format de réponse demandé (en-tête Accept) n'est pas disponible.",
                    "The requested response format (Accept header) is not available.");
            case UNSUPPORTED_MEDIA_TYPE -> LocalizedMessage.of(
                    "Le format du corps de la requête (en-tête Content-Type) n'est pas pris en charge.",
                    "The request body format (Content-Type header) is not supported.");
            case INTERNAL_ERROR -> UNEXPECTED;
            default -> LocalizedMessage.of(
                    "La requête est mal formée : un paramètre, un en-tête ou le corps est illisible.",
                    "The request is malformed: a parameter, a header or the body is unreadable.");
        };
    }
}
