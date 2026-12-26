package com.skyrocket.core.docai;

import com.skyrocket.core.docai.checks.Extraction;

/**
 * Lecture d'une pièce par un modèle multimodal (ADR-0013) : rend les champs lus, leur confiance et le type reconnu ;
 * ne décide rien. Une pièce illisible rend {@link Extraction#unreadable}, une lecture refusée par le modèle
 * {@link Extraction#refused} ; une panne technique lève {@link DocumentUnderstandingException}.
 */
public interface DocumentUnderstandingPort {

    Extraction read(UnderstandingRequest request);
}
