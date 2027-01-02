package com.skyrocket.core.claims;

import java.time.Instant;
import java.util.UUID;

/** Événement publié à la déclaration d'un sinistre, avec son état après la vérification de la garantie. */
public record ClaimDeclared(UUID claimId, String number, UUID policyId, ClaimStatus status, Instant declaredAt) {}
