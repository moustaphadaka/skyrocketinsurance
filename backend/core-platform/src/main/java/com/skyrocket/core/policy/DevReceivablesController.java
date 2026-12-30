package com.skyrocket.core.policy;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Passe des impayés à la demande ({@code skyrocket.receivables.dev-sweep=true} seulement, jamais en production) : hors
 * de {@code /api/} et des contrats, l'administrateur du locataire la joue à une date donnée, pour un contrat ou pour tout
 * le locataire, pour les démonstrations et les parcours de bout en bout.
 */
@RestController
@ConditionalOnProperty(name = "skyrocket.receivables.dev-sweep", havingValue = "true")
class DevReceivablesController {

    private static final String TENANT_ADMIN = "TENANT_ADMIN";

    private final ReceivablesSweep sweep;

    DevReceivablesController(ReceivablesSweep sweep) {
        this.sweep = sweep;
    }

    @PostMapping(path = "/dev/receivables/sweep", produces = MediaType.APPLICATION_JSON_VALUE)
    ReceivablesSweep.Result sweep(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate on,
            @RequestParam(required = false) UUID policyId) {
        Actor.current().requireAnyRole(TENANT_ADMIN);
        return sweep.sweep(TenantContext.require(), on, policyId);
    }
}
