package com.skyrocket.core.billing;

/** État d'une session de caisse : ouverte, close par le caissier, approuvée par un administrateur. */
public enum CashSessionStatus {
    OPEN,
    CLOSED,
    APPROVED
}
