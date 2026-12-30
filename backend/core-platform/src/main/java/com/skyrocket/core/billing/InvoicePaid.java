package com.skyrocket.core.billing;

import java.util.UUID;

/**
 * Échéance d'un contrat (ou prime complémentaire d'un avenant, {@code instalment} nul) payée et lettrée sur sa demande
 * de paiement confirmée, avec le terme de l'échéance : publiée dans la transaction du lettrage ; le contrat en rend la
 * quittance en PDF et, pour la première échéance d'un terme proposé, renouvelle le contrat.
 */
public record InvoicePaid(UUID invoiceId, UUID subjectId, String number, Integer instalment, Integer term) {}
