package com.skyrocket.core.billing;

import java.util.UUID;

/**
 * Remboursement d'une quittance effectué et enregistré par l'administrateur : publié dans la transaction de
 * l'enregistrement ; le contrat en rend la quittance de remboursement en PDF.
 */
public record InvoiceRefunded(UUID invoiceId, UUID subjectId, String number) {}
