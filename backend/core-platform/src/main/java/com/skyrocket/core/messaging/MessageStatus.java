package com.skyrocket.core.messaging;

/**
 * État d'un message sortant : en file ({@code QUEUED}), accepté par le fournisseur ({@code SENT}), remis au téléphone
 * ({@code DELIVERED}), lu ({@code READ}), en échec définitif ({@code FAILED}) ou remplacé par un SMS après l'échec du
 * WhatsApp ({@code FALLBACK}).
 */
public enum MessageStatus {
    QUEUED,
    SENT,
    DELIVERED,
    READ,
    FAILED,
    FALLBACK
}
