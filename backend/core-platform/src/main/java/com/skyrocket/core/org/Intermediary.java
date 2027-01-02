package com.skyrocket.core.org;

/** Organisation intermédiaire qui vend à la commission (§3.2) : agence, point de vente, agent général ou courtier. */
public record Intermediary(String organization, String name, OrganizationKind kind) {}
