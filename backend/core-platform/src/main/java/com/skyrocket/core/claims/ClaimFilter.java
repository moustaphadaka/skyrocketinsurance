package com.skyrocket.core.claims;

import java.util.UUID;

/** Filtre de la liste des sinistres : état, contrat et numéro exact, chacun facultatif. */
public record ClaimFilter(ClaimStatus status, UUID policyId, String number) {}
