package com.skyrocket.core.org;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.web.CursorPage;
import com.skyrocket.core.common.web.Languages;
import com.skyrocket.core.common.web.Link;
import com.skyrocket.core.org.DelegationService.DecisionRequest;
import com.skyrocket.core.org.DelegationService.SubmitDelegationRequest;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Délégations datées à double validation et conventions de délégation (§3.3, §3.5). */
@RestController
class DelegationController {

    static final String DELEGATIONS = "/api/v1/delegations";
    static final String AGREEMENTS = "/api/v1/delegation-agreements";

    private final DelegationService service;

    DelegationController(DelegationService service) {
        this.service = service;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PowersView(
            List<String> products,
            String maxSumInsured,
            String maxDiscountPercent,
            int referralLevel,
            boolean canIssue,
            boolean canCancel,
            String maxClaimPayment) {

        static PowersView of(Powers powers) {
            return new PowersView(DelegationService.sorted(powers.products()), text(powers.maxSumInsured()),
                    text(powers.maxDiscountPercent()), powers.referralLevel(), powers.canIssue(), powers.canCancel(),
                    text(powers.maxClaimPayment()));
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record DelegationView(
            UUID id,
            HolderType holderType,
            String holder,
            LocalDate validFrom,
            PowersView powers,
            CommissionTerms commission,
            DelegationStatus status,
            String proposedBy,
            Instant proposedAt,
            String decidedBy,
            Instant decidedAt,
            String reason,
            String onBehalfReason,
            Map<String, Link> _links) {

        /**
         * Délégation vue par l'acteur : en attente, {@code approve} et {@code reject} pour un autre administrateur que
         * le proposant, {@code approveOnBehalf} et {@code rejectOnBehalf} pour le proposant (ADR-0049).
         */
        static DelegationView of(Delegation delegation, Actor actor) {
            String self = DELEGATIONS + "/" + delegation.id();
            Map<String, Link> links = new LinkedHashMap<>();
            links.put("self", new Link(self));
            if (delegation.status() == DelegationStatus.PENDING) {
                String suffix = delegation.proposedBy().equals(actor.username()) ? "OnBehalf" : "";
                links.put("approve" + suffix, new Link(self + "/approve"));
                links.put("reject" + suffix, new Link(self + "/reject"));
            }
            return new DelegationView(delegation.id(), delegation.holderType(), delegation.holder(),
                    delegation.validFrom(), PowersView.of(delegation.powers()), delegation.commission(),
                    delegation.status(),
                    delegation.proposedBy(), delegation.proposedAt(), delegation.decidedBy(), delegation.decidedAt(),
                    delegation.reason(), delegation.onBehalfReason(), links);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record AgreementView(
            String code,
            String reference,
            String carrier,
            String distributor,
            LocalDate signedOn,
            String commissionPercent,
            int remittanceDays,
            String bordereauFrequency,
            DelegationView effective,
            List<DelegationView> pending,
            Map<String, Link> _links) {

        static AgreementView of(DelegationAgreement agreement, Delegation effective, List<Delegation> pending,
                Actor actor) {
            return new AgreementView(agreement.code(), agreement.reference(), agreement.carrier(),
                    agreement.distributor(), agreement.signedOn(), agreement.commissionPercent().toPlainString(),
                    agreement.remittanceDays(), agreement.bordereauFrequency(),
                    effective == null ? null : DelegationView.of(effective, actor),
                    pending == null ? null : pending.stream().map(delegation -> DelegationView.of(delegation, actor))
                            .toList(),
                    Map.of("self", new Link(AGREEMENTS + "/" + agreement.code()),
                            "delegations", new Link(DELEGATIONS + "?holderType=AGREEMENT&holder=" + agreement.code())));
        }
    }

    @GetMapping(path = AGREEMENTS, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CursorPage<AgreementView>> listDelegationAgreements(
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            HttpServletRequest request) {
        Actor actor = Actor.current();
        return ok(request, OrganizationController.page(service.agreements(actor),
                agreement -> AgreementView.of(agreement, null, null, actor), cursor, limit, request));
    }

    @GetMapping(path = AGREEMENTS + "/{code}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AgreementView> getDelegationAgreement(@PathVariable String code, HttpServletRequest request) {
        Actor actor = Actor.current();
        DelegationService.AgreementDetails details = service.agreement(actor, code);
        return ok(request, AgreementView.of(details.agreement(), details.effective(), details.pending(), actor));
    }

    @GetMapping(path = DELEGATIONS, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CursorPage<DelegationView>> listDelegations(
            @RequestParam(required = false) String holderType,
            @RequestParam(required = false) String holder,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            HttpServletRequest request) {
        Actor actor = Actor.current();
        return ok(request, OrganizationController.page(service.list(actor, holderType, holder),
                delegation -> DelegationView.of(delegation, actor), cursor, limit, request));
    }

    @GetMapping(path = DELEGATIONS + "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<DelegationView> getDelegation(@PathVariable UUID id, HttpServletRequest request) {
        Actor actor = Actor.current();
        return ok(request, DelegationView.of(service.find(actor, id), actor));
    }

    @PostMapping(path = DELEGATIONS, consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<DelegationView> submitDelegation(@RequestBody SubmitDelegationRequest body, HttpServletRequest request) {
        Actor actor = Actor.current();
        Delegation proposed = service.submit(actor, body);
        return ResponseEntity.created(URI.create(DELEGATIONS + "/" + proposed.id()))
                .header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request))
                .body(DelegationView.of(proposed, actor));
    }

    @PostMapping(
            path = DELEGATIONS + "/{id}/approve",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<DelegationView> approveDelegation(
            @PathVariable UUID id, @RequestBody(required = false) DecisionRequest body, HttpServletRequest request) {
        Actor actor = Actor.current();
        return ok(request, DelegationView.of(service.decide(actor, id, DelegationStatus.APPROVED, body), actor));
    }

    @PostMapping(
            path = DELEGATIONS + "/{id}/reject",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<DelegationView> rejectDelegation(
            @PathVariable UUID id, @RequestBody DecisionRequest body, HttpServletRequest request) {
        Actor actor = Actor.current();
        return ok(request, DelegationView.of(service.decide(actor, id, DelegationStatus.REJECTED, body), actor));
    }

    private static <T> ResponseEntity<T> ok(HttpServletRequest request, T body) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request)).body(body);
    }

    private static String text(BigDecimal value) {
        return value == null ? null : value.toPlainString();
    }
}
