/**
 * Journal d'audit (§8.6) : entrées en ajout seul, chaînées par locataire, vérifiables. API publique :
 * {@link com.skyrocket.core.audit.AuditTrail}.
 */
@ApplicationModule(displayName = "Journal d'audit")
package com.skyrocket.core.audit;

import org.springframework.modulith.ApplicationModule;
