package com.skyrocket.core.billing;

/**
 * États d'une quittance (§5.8). Une prime est émise ({@code ISSUED}) puis payée ({@code PAID}) ou annulée
 * ({@code CANCELLED}) ; un remboursement est émis puis remboursé ({@code REFUNDED}). Le paiement partiel n'existe pas
 * à ce lot : un paiement règle toute la quittance.
 */
public enum InvoiceStatus {
    ISSUED,
    PAID,
    CANCELLED,
    REFUNDED
}
