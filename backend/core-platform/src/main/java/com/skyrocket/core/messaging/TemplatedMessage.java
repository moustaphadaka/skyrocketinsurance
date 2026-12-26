package com.skyrocket.core.messaging;

import java.util.Map;
import java.util.UUID;

/**
 * Message au client tiré d'un modèle : code du modèle, langue du client (le français à défaut), paramètres, canal,
 * téléphone E.164, objet de l'envoi, identifiant de l'objet et client destinataire (facultatif).
 */
public record TemplatedMessage(String template, String language, Map<String, String> params, MessageChannel channel,
        String recipient, String purpose, UUID subjectId, UUID partyId) {

    public TemplatedMessage {
        params = Map.copyOf(params);
    }
}
