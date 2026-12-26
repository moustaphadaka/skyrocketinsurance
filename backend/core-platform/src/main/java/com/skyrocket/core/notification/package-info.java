/**
 * Notifications au client (§8.7) : devis émis, pièce refusée, paiement reçu et contrat émis, envoyés par WhatsApp ou
 * SMS selon le canal préféré du client, dans sa langue, et mis en file dans la transaction de l'événement.
 */
@ApplicationModule(displayName = "Notifications au client")
package com.skyrocket.core.notification;

import org.springframework.modulith.ApplicationModule;
