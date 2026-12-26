package com.skyrocket.core.messaging;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Réglages des fournisseurs réels : API SMS d'Orange ({@code skyrocket.messaging.orange.*}) et API WhatsApp Business
 * Cloud ({@code skyrocket.messaging.whatsapp.*}). Les secrets viennent de l'environnement, jamais du dépôt.
 */
@ConfigurationProperties("skyrocket.messaging")
public record MessagingProperties(@DefaultValue Orange orange, @DefaultValue WhatsApp whatsapp) {

    /**
     * Orange : adresse de l'API, identifiants OAuth 2 de l'application, numéro d'expéditeur (chiffres, indicatif
     * compris), nom d'expéditeur affiché et jeton secret de l'adresse des accusés de réception.
     */
    public record Orange(@DefaultValue("https://api.orange.com") String baseUrl, String clientId, String clientSecret,
            String sender, @DefaultValue("SkyRocket") String senderName, String webhookToken) {}

    /**
     * WhatsApp Business Cloud : adresse et version de l'API Graph, identifiant du numéro d'envoi, jeton d'accès,
     * secret d'application (signature des accusés) et jeton de vérification du webhook.
     */
    public record WhatsApp(@DefaultValue("https://graph.facebook.com") String baseUrl,
            @DefaultValue("v23.0") String apiVersion, String phoneNumberId, String accessToken, String appSecret,
            String verifyToken) {}
}
