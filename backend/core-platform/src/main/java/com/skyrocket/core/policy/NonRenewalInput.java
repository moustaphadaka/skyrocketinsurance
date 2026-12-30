package com.skyrocket.core.policy;

/** Non-renouvellement (§5.7) : motif (demande de l'assuré ou décision de l'assureur) et note facultative. */
public record NonRenewalInput(NonRenewalReason reason, String note) {}
