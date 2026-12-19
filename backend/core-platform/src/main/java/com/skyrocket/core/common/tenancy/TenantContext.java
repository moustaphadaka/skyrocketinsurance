package com.skyrocket.core.common.tenancy;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Locataire de la requête en cours (§8.6). Renseigné à partir du jeton d'accès ; lu par la couche de
 * persistance pour activer l'isolation des lignes (RLS). Sans locataire, aucune donnée de locataire
 * n'est accessible.
 */
public final class TenantContext {

    private static final ThreadLocal<UUID> CURRENT = new ThreadLocal<>();

    private TenantContext() {}

    /** Locataire courant, s'il y en a un. */
    public static Optional<UUID> current() {
        return Optional.ofNullable(CURRENT.get());
    }

    /** Locataire courant ; à défaut, erreur {@code TENANT_CONTEXT_MISSING} (403). */
    public static UUID require() {
        return current()
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.TENANT_CONTEXT_MISSING,
                        LocalizedMessage.of(
                                "Le jeton d'accès ne porte pas de locataire valide (revendication tenant_id).",
                                "The access token carries no valid tenant (tenant_id claim).")));
    }

    /** Ouvre une portée dans laquelle le locataire donné est courant ; la fermeture restaure le précédent. */
    public static Scope open(UUID tenantId) {
        UUID previous = CURRENT.get();
        CURRENT.set(tenantId);
        return () -> {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        };
    }

    /** Exécute un traitement pour le locataire donné. */
    public static <T> T callAs(UUID tenantId, Supplier<T> work) {
        try (Scope scope = open(tenantId)) {
            return work.get();
        }
    }

    /** Portée d'un locataire ; à fermer dans un bloc try-with-resources. */
    @FunctionalInterface
    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }
}
