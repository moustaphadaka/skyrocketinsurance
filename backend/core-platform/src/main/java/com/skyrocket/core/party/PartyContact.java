package com.skyrocket.core.party;

/** Contact d'un client : téléphone E.164 (joignable ou non par WhatsApp) ou adresse électronique. */
public record PartyContact(ContactKind kind, String value, boolean primary, boolean whatsapp) {}
