package com.skyrocket.core.docai.checks;

import com.skyrocket.core.docai.PieceStatus;
import com.skyrocket.kernel.error.LocalizedMessage;

/** Décision sur une pièce et consigne (nulle pour une pièce validée). */
public record Decision(PieceStatus status, LocalizedMessage instruction) {
}
