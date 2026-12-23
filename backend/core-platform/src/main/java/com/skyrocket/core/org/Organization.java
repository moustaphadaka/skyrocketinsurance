package com.skyrocket.core.org;

import java.util.UUID;

/**
 * Organisation : direction, agence, point de vente ou intermédiaire, rattachée à une entité légale et, sauf la
 * racine, à une organisation parente de la même entité. {@code legalEntity} et {@code parent} sont des codes.
 */
public record Organization(
        UUID id,
        String code,
        String name,
        OrganizationKind kind,
        String legalEntity,
        String parent,
        OrganizationStatus status,
        long version) {}
