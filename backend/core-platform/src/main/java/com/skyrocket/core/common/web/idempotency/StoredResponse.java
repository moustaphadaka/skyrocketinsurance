package com.skyrocket.core.common.web.idempotency;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpHeaders;
import org.springframework.web.util.ContentCachingResponseWrapper;

/** Réponse conservée sous une clé d'idempotence, rejouée à l'identique. */
record StoredResponse(
        int status, String contentType, String contentLanguage, byte[] body, String location, String etag) {

    static StoredResponse of(ContentCachingResponseWrapper response) {
        return new StoredResponse(
                response.getStatus(),
                response.getContentType(),
                response.getHeader(HttpHeaders.CONTENT_LANGUAGE),
                response.getContentAsByteArray(),
                response.getHeader(HttpHeaders.LOCATION),
                response.getHeader(HttpHeaders.ETAG));
    }

    void writeTo(HttpServletResponse response) throws IOException {
        response.setStatus(status);
        if (contentType != null) {
            response.setContentType(contentType);
        }
        if (contentLanguage != null) {
            response.setHeader(HttpHeaders.CONTENT_LANGUAGE, contentLanguage);
        }
        if (location != null) {
            response.setHeader(HttpHeaders.LOCATION, location);
        }
        if (etag != null) {
            response.setHeader(HttpHeaders.ETAG, etag);
        }
        response.setContentLength(body.length);
        response.getOutputStream().write(body);
    }
}
