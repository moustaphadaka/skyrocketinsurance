package com.skyrocket.core.attestation;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.common.web.Link;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Représentations des attestations (contrat {@code attestation.yaml}). */
final class AttestationViews {

    static final String ATTESTATIONS = "/api/v1/attestations";

    private AttestationViews() {}

    static String attestation(UUID id) {
        return ATTESTATIONS + "/" + id;
    }

    record PolicyRef(UUID id, String number) {}

    /** Attestation pour les utilisateurs du locataire : tout, y compris l'assuré et le motif d'annulation. */
    record AttestationView(
            UUID id,
            String number,
            String status,
            PolicyRef policy,
            String holder,
            String plate,
            String product,
            Instant startsAt,
            LocalDate endsOn,
            String insurer,
            Instant issuedAt,
            String issuedBy,
            @JsonInclude(JsonInclude.Include.NON_NULL) Instant revokedAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) String revokedBy,
            @JsonInclude(JsonInclude.Include.NON_NULL) String revocationReason,
            String verificationUrl,
            long version,
            Map<String, Link> _links) {

        static AttestationView of(Attestation attestation, AttestationStatus status, String verificationUrl,
                boolean canRevoke) {
            Map<String, Link> links = new LinkedHashMap<>();
            links.put("self", new Link(attestation(attestation.id())));
            links.put("policy", new Link("/api/v1/policies/" + attestation.policyId()));
            links.put("verification", new Link(verificationUrl));
            if (canRevoke) {
                links.put("revoke", new Link(attestation(attestation.id()) + "/revocation"));
            }
            return new AttestationView(attestation.id(), attestation.number(), status.name(),
                    new PolicyRef(attestation.policyId(), attestation.policyNumber()), attestation.holder(),
                    attestation.plate(), attestation.product(), attestation.startsAt(), attestation.endsOn(),
                    attestation.insurer(), attestation.issuedAt(), attestation.issuedBy(), attestation.revokedAt(),
                    attestation.revokedBy(), attestation.revocationReason(), verificationUrl, attestation.version(),
                    links);
        }
    }

    /** Vérification publique : le strict nécessaire (§5.9). */
    record VerificationView(
            String number,
            String status,
            String plate,
            Instant startsAt,
            LocalDate endsOn,
            String insurer,
            @JsonInclude(JsonInclude.Include.NON_NULL) Instant revokedAt,
            Instant checkedAt) {

        static VerificationView of(PublicAttestation attestation) {
            return new VerificationView(attestation.number(), attestation.status().name(), attestation.plate(),
                    attestation.startsAt(), attestation.endsOn(), attestation.insurer(), attestation.revokedAt(),
                    attestation.checkedAt());
        }
    }
}
