package com.skyrocket.core.org;

import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.UUID;

/**
 * Avis d'une validation faite au nom d'un autre, pour la file du rôle remplacé.
 *
 * @param onBehalfOf rôle remplacé, qui est aussi la file de l'avis : {@code LEGAL_REVIEWER}, {@code TENANT_ADMIN}
 * @param action action faite : « Visa juridique »
 * @param subjectType type de l'objet : {@code PRODUCT_VERSION}
 * @param subjectId identifiant de l'objet
 * @param subjectLabel libellé lisible de l'objet
 * @param link écran de l'objet
 */
public record OnBehalfNotice(
        String onBehalfOf, LocalizedMessage action, String subjectType, UUID subjectId, String subjectLabel,
        String link) {}
