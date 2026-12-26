package com.skyrocket.core.billing;

/**
 * Port vers l'opérateur de mobile money. Au P0, un simulateur signé ({@code skyrocket.payments.provider=simulator})
 * tient lieu de l'adaptateur Orange Money, qui viendra avec le contrat marchand. Toute méthode peut lever
 * {@link PaymentGatewayException}.
 */
public interface MobileMoneyGateway {

    /** Nom du fournisseur, gardé sur chaque demande ({@code simulator}, {@code orange-money}…). */
    String provider();

    /** Envoie la demande au téléphone du payeur. */
    void request(GatewayRequest request);

    /** Statut de la demande chez l'opérateur. */
    GatewayStatus status(String reference);

    /** Retire la demande chez l'opérateur, si elle y est encore en attente. */
    void cancel(String reference);

    /**
     * Lit une notification reçue : en-têtes (noms sans casse) et corps brut. 401 {@code AUTHENTICATION_REQUIRED} si la
     * signature ou l'horodatage ne sont pas valides ; 400 si le corps signé est mal formé.
     */
    PaymentNotification parse(java.util.Map<String, String> headers, byte[] body);
}
