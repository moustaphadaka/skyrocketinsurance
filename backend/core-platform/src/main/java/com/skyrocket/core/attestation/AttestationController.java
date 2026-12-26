package com.skyrocket.core.attestation;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.web.EntityTags;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** Attestation d'un contrat et annulation (§5.9, contrat {@code attestation.yaml}). */
@RestController
class AttestationController {

    private final Attestations attestations;

    AttestationController(Attestations attestations) {
        this.attestations = attestations;
    }

    @GetMapping(path = "/api/v1/policies/{id}/attestation", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AttestationViews.AttestationView> getPolicyAttestation(@PathVariable UUID id) {
        Actor actor = Actor.current();
        Attestation attestation = attestations.forPolicy(actor, id)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, LocalizedMessage.of(
                        "Aucune attestation pour le contrat " + id + " dans votre locataire.",
                        "No certificate for policy " + id + " in your tenant.")));
        return ok(actor, attestation);
    }

    @GetMapping(path = AttestationViews.ATTESTATIONS + "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AttestationViews.AttestationView> getAttestation(@PathVariable UUID id) {
        Actor actor = Actor.current();
        return ok(actor, attestations.find(actor, id));
    }

    @PostMapping(path = AttestationViews.ATTESTATIONS + "/{id}/revocation", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AttestationViews.AttestationView> revokeAttestation(@PathVariable UUID id,
            @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        Actor actor = Actor.current();
        JsonNode reason = body == null ? null : body.get("reason");
        Attestation revoked = attestations.revoke(actor, id,
                current -> EntityTags.requireMatch(request, current, AttestationViews.attestation(id)),
                reason != null && reason.isString() ? reason.asString() : null);
        return ok(actor, revoked);
    }

    private ResponseEntity<AttestationViews.AttestationView> ok(Actor actor, Attestation attestation) {
        return ResponseEntity.ok()
                .eTag(EntityTags.of(attestation.version()))
                .body(AttestationViews.AttestationView.of(attestation, attestations.statusNow(attestation),
                        attestations.verificationUrl(attestation), attestations.canRevoke(actor, attestation)));
    }
}
