package com.skyrocket.core.evidence;

/** Document présenté ou remis à une étape : nature, titre et empreinte SHA-256 (hexadécimal). */
public record EvidenceDocument(String kind, String title, String sha256) {}
