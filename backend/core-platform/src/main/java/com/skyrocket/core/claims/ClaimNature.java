package com.skyrocket.core.claims;

import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.Set;

/**
 * Nature d'un sinistre déclaré et natures de garantie du produit qui peuvent y répondre (§6.2, question « la garantie
 * touchée est-elle souscrite ? »).
 */
public enum ClaimNature {
    COLLISION(LocalizedMessage.of("Collision, accident", "Collision"), Set.of("OWN_DAMAGE", "LIABILITY")),
    THEFT(LocalizedMessage.of("Vol", "Theft"), Set.of("THEFT")),
    FIRE(LocalizedMessage.of("Incendie", "Fire"), Set.of("FIRE")),
    GLASS_BREAKAGE(LocalizedMessage.of("Bris de glace", "Glass breakage"), Set.of("GLASS_BREAKAGE")),
    WATER_DAMAGE(LocalizedMessage.of("Dégât des eaux", "Water damage"), Set.of("WATER_DAMAGE")),
    NATURAL_EVENT(LocalizedMessage.of("Événement naturel", "Natural event"), Set.of("NATURAL_EVENTS")),
    ELECTRICAL_DAMAGE(LocalizedMessage.of("Dommage électrique", "Electrical damage"), Set.of("ELECTRICAL_DAMAGE")),
    BODILY_INJURY(LocalizedMessage.of("Dommage corporel", "Bodily injury"),
            Set.of("LIABILITY", "DRIVER_PERSONAL_ACCIDENT", "PASSENGERS")),
    BREAKDOWN(LocalizedMessage.of("Panne, assistance", "Breakdown"), Set.of("ASSISTANCE")),
    LEGAL_DISPUTE(LocalizedMessage.of("Litige", "Legal dispute"), Set.of("LEGAL_DEFENCE")),
    OTHER(LocalizedMessage.of("Autre", "Other"), Set.of("OTHER"));

    private final LocalizedMessage label;
    private final Set<String> coverageNatures;

    ClaimNature(LocalizedMessage label, Set<String> coverageNatures) {
        this.label = label;
        this.coverageNatures = coverageNatures;
    }

    /** Libellé de la nature, en français et en anglais. */
    public LocalizedMessage label() {
        return label;
    }

    /** Natures de garantie ({@code CoverageNature} de la fiche garantie) qui répondent à ce sinistre. */
    public Set<String> coverageNatures() {
        return coverageNatures;
    }
}
