package com.skyrocket.core.billing;

import com.skyrocket.core.common.security.Actor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Bordereau mensuel des commissions d'un intermédiaire (contrat {@code billing.yaml}, ADR-0050). */
@RestController
class CommissionController {

    private final CommissionStatements statements;

    CommissionController(CommissionStatements statements) {
        this.statements = statements;
    }

    @GetMapping(path = CommissionViews.STATEMENTS, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CommissionViews.StatementView> getCommissionStatement(
            @RequestParam(required = false) String period, @RequestParam(required = false) String organization) {
        return ResponseEntity.ok(CommissionViews.StatementView.of(
                statements.statement(Actor.current(), period, organization)));
    }
}
