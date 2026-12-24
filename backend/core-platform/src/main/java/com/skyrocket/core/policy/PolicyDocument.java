package com.skyrocket.core.policy;

import com.skyrocket.core.document.StoredDocument;

/** Document d'un contrat avec ses octets (PDF). */
public record PolicyDocument(StoredDocument document, byte[] content) {}
