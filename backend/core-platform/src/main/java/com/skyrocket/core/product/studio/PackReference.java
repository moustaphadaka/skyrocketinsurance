package com.skyrocket.core.product.studio;

import com.skyrocket.core.referential.JurisdictionPack;

/** Pack juridictionnel appliqué ({@code PackReference} du contrat) : juridiction, version et entrée en vigueur. */
record PackReference(String jurisdiction, String version, String effectiveFrom) {

    /** Référence du pack, ou null sans pack. */
    static PackReference of(JurisdictionPack pack) {
        return pack == null
                ? null
                : new PackReference(pack.jurisdiction(), pack.version(), pack.effectiveFrom().toString());
    }
}
