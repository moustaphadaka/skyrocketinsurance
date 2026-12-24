package com.skyrocket.core.party;

import java.time.Instant;
import java.util.Set;

/**
 * Consentement daté, accordé ou refusé, et le canal par lequel il a été recueilli. Les consentements ne
 * s'écrivent qu'en ajout : le dernier par finalité fait foi.
 */
public record Consent(ConsentPurpose purpose, boolean granted, String channel, Instant recordedAt, String recordedBy) {

    /** Canaux admis : recueil par l'intermédiaire, sur papier signé, en ligne par le client. */
    public static final Set<String> CHANNELS = Set.of("ASSISTED", "PAPER", "ONLINE");
}
