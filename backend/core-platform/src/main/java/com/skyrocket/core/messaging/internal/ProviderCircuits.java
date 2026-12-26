package com.skyrocket.core.messaging.internal;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Disjoncteurs des fournisseurs (§8.7) : après {@value #THRESHOLD} échecs consécutifs, le fournisseur n'est plus
 * sollicité pendant {@link #OPEN_FOR} ; un succès referme le circuit, un échec à la réouverture le rouvre aussitôt.
 * État en mémoire, propre à chaque instance de l'application.
 */
public class ProviderCircuits {

    public static final int THRESHOLD = 5;
    static final Duration OPEN_FOR = Duration.ofSeconds(60);

    private record State(int failures, Instant openUntil) {}

    private final ConcurrentMap<String, State> states = new ConcurrentHashMap<>();

    /** Compte un échec du circuit ; l'ouvre au seuil. */
    public void failure(String circuit, Instant now) {
        states.compute(circuit, (key, state) -> {
            int failures = (state == null ? 0 : state.failures()) + 1;
            Instant openUntil = failures >= THRESHOLD ? now.plus(OPEN_FOR) : state == null ? null : state.openUntil();
            return new State(failures, openUntil);
        });
    }

    /** Referme le circuit. */
    public void success(String circuit) {
        states.remove(circuit);
    }

    /** Vrai si le circuit est ouvert à {@code now}. */
    public boolean isOpen(String circuit, Instant now) {
        State state = states.get(circuit);
        return state != null && state.openUntil() != null && now.isBefore(state.openUntil());
    }

    /** Instant de réouverture du circuit, {@code now} s'il est fermé. */
    public Instant reopensAt(String circuit, Instant now) {
        State state = states.get(circuit);
        return state == null || state.openUntil() == null || !now.isBefore(state.openUntil()) ? now : state.openUntil();
    }

    /** Referme tous les circuits. */
    public void reset() {
        states.clear();
    }
}
