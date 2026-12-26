package com.skyrocket.core.messaging;

import java.util.Map;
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

    /**
     * Message à remettre : identifiant, téléphone E.164, texte rendu et, s'il vient d'un modèle, son code, sa langue et
     * ses paramètres (un fournisseur WhatsApp envoie le modèle approuvé correspondant).
     */
    record Delivery(UUID messageId, String recipient, String text, String template, String language,
            Map<String, String> params) {}

    /** Accusé d'acceptation du fournisseur. */
    record ProviderReceipt(String reference) {}
}
