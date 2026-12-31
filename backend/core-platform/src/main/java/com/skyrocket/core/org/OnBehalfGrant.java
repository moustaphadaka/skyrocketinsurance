package com.skyrocket.core.org;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Autorisation rendue par {@link AdminValidation#authorize} après le contrôle du rôle, du motif et du code de
 * l'administrateur : elle ne se crée que dans ce module.
 */
public final class OnBehalfGrant {

    private final String admin;
    private final String reason;

    OnBehalfGrant(String admin, String reason) {
        this.admin = Objects.requireNonNull(admin, "admin");
        this.reason = Objects.requireNonNull(reason, "reason");
    }

    /** Identifiant de l'administrateur qui agit. */
    public String admin() {
        return admin;
    }

    /** Motif du recours, sans espaces autour. */
    public String reason() {
        return reason;
    }

    /**
     * Détails d'audit du recours, à ajouter à ceux de l'action : {@code onBehalf}, {@code onBehalfOf} (un rôle, ou
     * {@code CLIENT}), {@code onBehalfReason} et {@code fourEyesLifted}.
     */
    public Map<String, Object> details(String onBehalfOf, boolean fourEyesLifted) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("onBehalf", true);
        details.put("onBehalfOf", onBehalfOf);
        details.put("onBehalfReason", reason);
        details.put("fourEyesLifted", fourEyesLifted);
        return details;
    }

    @Override
    public String toString() {
        return "OnBehalfGrant[admin=" + admin + "]";
    }
}
