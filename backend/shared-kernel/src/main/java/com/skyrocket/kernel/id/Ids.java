package com.skyrocket.kernel.id;

import com.github.f4b6a3.uuid.UuidCreator;
import java.util.UUID;

/** Identifiants techniques : UUID version 7, ordonnés dans le temps (§8.6). */
public final class Ids {

    private Ids() {}

    /** Nouvel identifiant UUID v7, strictement croissant au sein du processus. */
    public static UUID newId() {
        return UuidCreator.getTimeOrderedEpoch();
    }
}
