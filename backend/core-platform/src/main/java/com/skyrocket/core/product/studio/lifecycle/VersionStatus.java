package com.skyrocket.core.product.studio.lifecycle;

/** Statuts d'une version de produit (§4.4). */
public enum VersionStatus {
    DRAFT,
    TECH_REVIEW,
    SUBMITTED,
    CHANGES_REQUESTED,
    LEGALLY_APPROVED,
    REJECTED,
    CARRIER_APPROVED,
    SCHEDULED,
    PUBLISHED,
    SUSPENDED,
    RETIRED,
    ARCHIVED
}
