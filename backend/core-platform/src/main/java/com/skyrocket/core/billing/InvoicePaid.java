package com.skyrocket.core.billing;

import java.util.UUID;

/**
 * Échéance d'un contrat (ou prime complémentaire d'un avenant, {@code instalment} nul) payée et lettrée sur sa demande
 * de paiement confirmée : publiée dans la transaction du lettrage ; le contrat en rend la quittance en PDF.
 */
public record InvoicePaid(UUID invoiceId, UUID subjectId, String number, Integer instalment) {}
