/**
 * Messages sortants (§5.1, §10 notifications) : port d'envoi par SMS et WhatsApp. Au P0, une boîte en mémoire pour
 * le développement et les tests ; les fournisseurs réels viendront avec l'incrément « SMS et WhatsApp ». API
 * publique : {@link com.skyrocket.core.messaging.OutboundMessages}.
 */
@ApplicationModule(displayName = "Messages sortants")
package com.skyrocket.core.messaging;

import org.springframework.modulith.ApplicationModule;
