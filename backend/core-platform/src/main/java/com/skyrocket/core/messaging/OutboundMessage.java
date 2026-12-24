package com.skyrocket.core.messaging;

import java.util.UUID;

/**
 * Message à envoyer : canal, destinataire (téléphone E.164), texte, objet de l'envoi (par exemple
 * {@code QUOTE_ACCEPTANCE}) et identifiant de l'objet concerné.
 */
public record OutboundMessage(MessageChannel channel, String recipient, String text, String purpose, UUID subjectId) {}
