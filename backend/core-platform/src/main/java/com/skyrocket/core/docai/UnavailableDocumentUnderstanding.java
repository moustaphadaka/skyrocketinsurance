package com.skyrocket.core.docai;

import com.skyrocket.core.docai.checks.Extraction;

/** Lecteur absent ({@code skyrocket.docai.provider=none}) : chaque lecture échoue ; les pièces finissent à vérifier. */
class UnavailableDocumentUnderstanding implements DocumentUnderstandingPort {

    @Override
    public Extraction read(UnderstandingRequest request) {
        throw new DocumentUnderstandingException("Aucun lecteur de pièces configuré (skyrocket.docai.provider=none).");
    }
}
