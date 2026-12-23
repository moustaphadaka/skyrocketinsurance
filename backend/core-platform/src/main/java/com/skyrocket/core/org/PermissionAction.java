package com.skyrocket.core.org;

import java.util.Set;

/**
 * Actions soumises à délégation (§3.4, §3.5), avec les rôles qui peuvent les demander et la valeur comparée au
 * plafond : capital assuré (ISSUE), pourcentage de remise (GRANT_DISCOUNT), niveau de renvoi (ARBITRATE_REFERRAL),
 * montant réglé (SETTLE_CLAIM) ; QUOTE et CANCEL n'en ont pas.
 */
public enum PermissionAction {
    QUOTE(Set.of("UNDERWRITER", "BROKER", "TENANT_ADMIN"), false),
    ISSUE(Set.of("UNDERWRITER", "BROKER", "TENANT_ADMIN"), true),
    GRANT_DISCOUNT(Set.of("UNDERWRITER", "BROKER", "TENANT_ADMIN"), true),
    ARBITRATE_REFERRAL(Set.of("UNDERWRITER", "TENANT_ADMIN"), true),
    CANCEL(Set.of("UNDERWRITER", "TENANT_ADMIN"), false),
    SETTLE_CLAIM(Set.of("CLAIMS_HANDLER", "TENANT_ADMIN"), true);

    private final Set<String> roles;
    private final boolean valued;

    PermissionAction(Set<String> roles, boolean valued) {
        this.roles = roles;
        this.valued = valued;
    }

    /** Rôles dont l'un est requis. */
    public Set<String> roles() {
        return roles;
    }

    /** Vrai si l'action se compare à un plafond et demande donc une valeur. */
    public boolean valued() {
        return valued;
    }
}
