package com.skyrocket.core.evidence;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Clé privée Ed25519 du cachet ({@code skyrocket.evidence.seal-key}, PKCS#8 en base64). Vide : aucune étape ne se
 * cachette (503 {@code EVIDENCE_SEAL_UNAVAILABLE}).
 */
@ConfigurationProperties("skyrocket.evidence")
record EvidenceProperties(String sealKey) {}
