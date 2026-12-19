package com.skyrocket.core.audit;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Vérification du journal d'audit (contrat {@code audit.yaml}). */
@RestController
class AuditController {

    static final String TENANT_ADMIN = "TENANT_ADMIN";

    private final AuditTrail trail;

    AuditController(AuditTrail trail) {
        this.trail = trail;
    }

    @GetMapping(path = "/api/v1/audit/verification", produces = MediaType.APPLICATION_JSON_VALUE)
    AuditVerification verifyAuditTrail() {
        TenantContext.require();
        Actor.current().requireAnyRole(TENANT_ADMIN);
        return trail.verify();
    }
}
