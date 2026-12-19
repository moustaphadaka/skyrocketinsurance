package com.skyrocket.core.product.studio;

import com.skyrocket.core.product.LocalizedText;
import com.skyrocket.core.product.studio.StudioRepository.VersionRow;
import com.skyrocket.core.product.studio.checks.CheckResult;
import com.skyrocket.core.product.studio.checks.ProductChecks;
import com.skyrocket.core.product.studio.lifecycle.VersionState;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Version lue avec ce qui s'en calcule : définition, résultats des contrôles et empreinte de la
 * définition courante.
 */
record StudioSnapshot(VersionRow row, JsonNode definition, List<CheckResult> checks, String currentFingerprint) {

    boolean checksPassed() {
        return ProductChecks.allPassed(checks);
    }

    /** Empreinte figée à la soumission, sinon celle de la définition courante. */
    String fingerprint() {
        return row.fingerprint() != null ? row.fingerprint() : currentFingerprint;
    }

    /** Nom de la version (celui de sa définition), à défaut celui du produit. */
    LocalizedText name() {
        JsonNode name = definition.path("name");
        if (name.path("fr").isString()) {
            return new LocalizedText(name.path("fr").asString(), name.path("en").isString() ? name.path("en").asString() : null);
        }
        return row.productName();
    }

    VersionState state() {
        return new VersionState(
                row.status(),
                row.thirdPartyCarrier(),
                row.createdBy(),
                row.submittedBy(),
                row.legal().by(),
                row.legal().fingerprint(),
                row.carrier().by(),
                row.carrier().fingerprint(),
                currentFingerprint,
                checksPassed());
    }
}
