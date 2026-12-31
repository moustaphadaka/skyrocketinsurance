package com.skyrocket.core.quote;

import java.time.Instant;
import java.util.UUID;

/**
 * Devis accepté au nom du client par un administrateur (ADR-0049) : publié dans la transaction de l'acceptation, pour
 * prévenir le client. Ne porte pas le motif, qui peut être interne.
 */
public record QuoteAcceptedOnBehalf(UUID quoteId, UUID partyId, String reference, String admin, Instant acceptedAt) {}
