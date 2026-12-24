package com.skyrocket.core.attestation;

import com.skyrocket.core.common.web.Languages;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Vérification publique d'une attestation (§5.9, contrat {@code attestation.yaml}) : sans jeton, page HTML pour un
 * navigateur (le QR code scanné) ou JSON minimal ; sans la bonne signature, 404 comme pour une attestation inconnue.
 * Jamais mise en cache, jamais indexée, sans référent transmis.
 */
@RestController
class VerificationController {

    static final String CSP = "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'";
    private static final MediaType HTML = new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8);

    private final Attestations attestations;

    VerificationController(Attestations attestations) {
        this.attestations = attestations;
    }

    @GetMapping(path = "/verify/attestations/{id}",
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.TEXT_HTML_VALUE})
    ResponseEntity<?> verifyAttestation(@PathVariable String id,
            @RequestParam(name = "s", required = false) String signature, HttpServletRequest request) {
        boolean html = prefersHtml(request);
        String language = Languages.resolve(request);
        Optional<PublicAttestation> found = identifier(id).flatMap(uuid -> attestations.verify(uuid, signature));
        if (found.isEmpty()) {
            if (html) {
                return guarded(ResponseEntity.status(HttpStatus.NOT_FOUND), true).contentType(HTML)
                        .body(VerificationPage.notFound(language));
            }
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, LocalizedMessage.of(
                    "Aucune attestation ne correspond à ce lien de vérification.",
                    "No certificate matches this verification link."));
        }
        if (html) {
            return guarded(ResponseEntity.ok(), true).contentType(HTML)
                    .body(VerificationPage.of(found.get(), language));
        }
        return guarded(ResponseEntity.ok(), false).contentType(MediaType.APPLICATION_JSON)
                .body(AttestationViews.VerificationView.of(found.get()));
    }

    /**
     * Vrai si le client nomme {@code text/html} avant {@code application/json} dans son en-tête Accept (un navigateur) ;
     * faux pour {@code *}{@code /*}, un en-tête absent ou illisible : le JSON est la réponse par défaut.
     */
    static boolean prefersHtml(HttpServletRequest request) {
        String accept = request.getHeader(HttpHeaders.ACCEPT);
        if (accept == null || accept.isBlank()) {
            return false;
        }
        try {
            for (MediaType type : MediaType.parseMediaTypes(accept)) {
                if (type.getQualityValue() == 0 || type.isWildcardType() || type.isWildcardSubtype()) {
                    continue;
                }
                if (type.isCompatibleWith(MediaType.TEXT_HTML)) {
                    return true;
                }
                if (type.isCompatibleWith(MediaType.APPLICATION_JSON)) {
                    return false;
                }
            }
            return false;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static ResponseEntity.BodyBuilder guarded(ResponseEntity.BodyBuilder builder, boolean html) {
        builder.cacheControl(CacheControl.noStore())
                .header("X-Robots-Tag", "noindex, nofollow")
                .header("Referrer-Policy", "no-referrer");
        if (html) {
            builder.header("Content-Security-Policy", CSP);
        }
        return builder;
    }

    private static Optional<UUID> identifier(String id) {
        try {
            return Optional.of(UUID.fromString(id));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
