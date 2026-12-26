/**
 * Attestations d'assurance (§5.9, ADR-0039) : numérotées, délivrées à l'émission du contrat avec leur PDF à QR code,
 * vérifiables sans jeton par une adresse signée, révocables par l'administrateur. Dépend du socle commun, du journal et
 * des documents ; le contrat en dépend. API publique : {@link com.skyrocket.core.attestation.Attestations}.
 */
@ApplicationModule(displayName = "Attestations")
package com.skyrocket.core.attestation;

import org.springframework.modulith.ApplicationModule;
