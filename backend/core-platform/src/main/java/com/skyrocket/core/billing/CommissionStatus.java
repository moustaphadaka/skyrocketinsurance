package com.skyrocket.core.billing;

/**
 * État d'une ligne de commission (§5.8) : due à l'émission, acquise quand la règle de la convention est remplie
 * (encaissement de la quittance par défaut), annulée avec sa quittance ou par une reprise.
 */
public enum CommissionStatus {
    PENDING,
    ACQUIRED,
    CANCELLED
}
