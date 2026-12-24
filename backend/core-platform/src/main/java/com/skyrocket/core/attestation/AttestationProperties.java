package com.skyrocket.core.attestation;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Paramètres des attestations.
 *
 * @param verificationKey clé HMAC (base64, 32 octets au moins) de la signature des adresses de vérification ; vide :
 *     aucune attestation ne se délivre (503 {@code ATTESTATION_UNAVAILABLE}) et toute vérification répond 404
 */
@ConfigurationProperties("skyrocket.attestation")
record AttestationProperties(String verificationKey) {
}
