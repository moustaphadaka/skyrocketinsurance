/**
 * Encaissement (§5.4) : demandes de paiement mobile money d'un devis prêt à émettre, compte marchand du locataire par
 * moyen de paiement, passerelle de l'opérateur (port {@link com.skyrocket.core.billing.MobileMoneyGateway}),
 * notifications signées, interrogation de statut et anomalies. Lit les devis, les clients, les tâches et le journal ;
 * aucun module ne dépend de l'encaissement. API publique : {@link com.skyrocket.core.billing.PaymentService}.
 */
@ApplicationModule(displayName = "Encaissement")
package com.skyrocket.core.billing;

import org.springframework.modulith.ApplicationModule;
