package com.skyrocket.core.product.studio.lifecycle;

import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;

/** Décision sur une action : permise, ou refusée avec un code d'erreur stable et une explication bilingue. */
public record Decision(StudioAction action, boolean allowed, ErrorCode reason, LocalizedMessage explanation) {

    static Decision allow(StudioAction action) {
        return new Decision(action, true, null, null);
    }

    static Decision refuse(StudioAction action, ErrorCode reason, LocalizedMessage explanation) {
        return new Decision(action, false, reason, explanation);
    }
}
