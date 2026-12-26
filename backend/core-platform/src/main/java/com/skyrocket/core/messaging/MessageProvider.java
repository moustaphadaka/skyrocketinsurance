package com.skyrocket.core.messaging;

import java.util.UUID;

/**
 * Port vers un fournisseur d'envoi pour un canal (§8.7) : API SMS d'Orange, API WhatsApp Business Cloud ou boîte en
 * mémoire du développement. {@link #send} lève {@link MessageProviderException} quand le fournisseur refuse ou ne
 * répond pas.
 */
public interface MessageProvider {

    /** Nom du fournisseur, gardé sur chaque message ({@code memory}, {@code orange}, {@code cloud}). */
    String name();

    /** Canal servi. */
    MessageChannel channel();

    /** Envoie le message ; rend la référence du fournisseur, qui identifie ses accusés. */
    ProviderReceipt send(Delivery delivery);

    /** Message à remettre : identifiant, téléphone E.164 et texte rendu. */
    record Delivery(UUID messageId, String recipient, String text) {}

    /** Accusé d'acceptation du fournisseur. */
    record ProviderReceipt(String reference) {}
}
