/**
 * Organisation d'un locataire (§3.3) : entités légales, arbre des organisations, marque, utilisateurs et leurs
 * rattachements, conventions de délégation et délégations chiffrées (§3.5), service « puis-je ? » (§9.11).
 * L'identité et les rôles des utilisateurs vivent dans Keycloak (ADR-0008, ADR-0028).
 */
@ApplicationModule(displayName = "Organisation")
package com.skyrocket.core.org;

import org.springframework.modulith.ApplicationModule;
