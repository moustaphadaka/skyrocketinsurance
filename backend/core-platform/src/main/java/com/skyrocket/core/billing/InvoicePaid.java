package com.skyrocket.core.billing;

import java.util.UUID;

/**
 * Échéance d'un contrat payée et lettrée sur sa demande de paiement confirmée ({@code instalment} sur N) : publiée dans
 * la transaction du lettrage ; le contrat en rend la quittance en PDF.
 */
public record InvoicePaid(UUID invoiceId, UUID subjectId, String number, int instalment) {}
