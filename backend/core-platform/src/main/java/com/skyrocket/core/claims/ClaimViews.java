package com.skyrocket.core.claims;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.claims.ClaimDeclarationInput.ThirdParty;
import com.skyrocket.core.claims.ClaimDeclarationInput.Victim;
import com.skyrocket.core.claims.ClaimDeclarationInput.Witness;
import com.skyrocket.core.common.web.Link;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Représentations HAL des sinistres (contrat {@code claims.yaml}, ADR-0051). */
final class ClaimViews {

    static final String CLAIMS = "/api/v1/claims";

    private ClaimViews() {}

    static String claim(UUID id) {
        return CLAIMS + "/" + id;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ClaimView(
            UUID id,
            String number,
            ClaimStatus status,
            PolicyRef policy,
            PartyRef party,
            ProductRef product,
            ClaimNature nature,
            String natureLabel,
            Instant occurredAt,
            Instant declaredAt,
            String declaredBy,
            String channel,
            String place,
            Coordinates coordinates,
            String circumstances,
            String policeReport,
            boolean amicableReport,
            Driver driver,
            List<ThirdParty> thirdParties,
            List<Victim> victims,
            List<Witness> witnesses,
            List<CheckView> checks,
            DecisionView decision,
            List<TransitionView> history,
            long version,
            Map<String, Link> _links) {

        /**
         * Vue du sinistre dans la langue demandée ; {@code history} nul dans les listes, {@code canDecide} ajoute les
         * liens open et reject.
         */
        static ClaimView of(Claim claim, List<ClaimTransition> history, boolean canDecide, String language) {
            Map<String, Link> links = new LinkedHashMap<>();
            links.put("self", new Link(claim(claim.id())));
            links.put("policy", new Link("/api/v1/policies/" + claim.policyId()));
            if (canDecide) {
                links.put("open", new Link(claim(claim.id()) + "/opening"));
                links.put("reject", new Link(claim(claim.id()) + "/rejection"));
            }
            return new ClaimView(
                    claim.id(),
                    claim.number(),
                    claim.status(),
                    new PolicyRef(claim.policyId(), claim.policyNumber()),
                    new PartyRef(claim.partyId(), claim.partyName()),
                    new ProductRef(claim.productCode(), claim.versionNumber()),
                    claim.nature(),
                    claim.nature().label().in(language),
                    claim.occurredAt(),
                    claim.declaredAt(),
                    claim.declaredBy(),
                    claim.channel(),
                    claim.place(),
                    claim.latitude() == null && claim.longitude() == null
                            ? null
                            : new Coordinates(claim.latitude(), claim.longitude()),
                    claim.circumstances(),
                    claim.policeReport(),
                    claim.amicableReport(),
                    claim.driverName() == null && claim.driverLicenceValid() == null
                                    && claim.usageAsDeclared() == null
                            ? null
                            : new Driver(claim.driverName(), claim.driverLicenceValid(), claim.usageAsDeclared()),
                    claim.thirdParties(),
                    claim.victims(),
                    claim.witnesses(),
                    claim.checks().stream()
                            .map(check -> new CheckView(check.code(), check.outcome(), check.message().in(language)))
                            .toList(),
                    claim.decidedBy() == null
                            ? null
                            : new DecisionView(claim.rejectionReason(),
                                    claim.rejectionReason() == null ? null : claim.rejectionReason().label().in(language),
                                    claim.decisionMotive(), claim.decidedBy(), claim.decidedAt()),
                    history == null ? null : history.stream().map(TransitionView::of).toList(),
                    claim.version(),
                    links);
        }
    }

    record PolicyRef(UUID id, String number) {}

    record PartyRef(UUID id, String name) {}

    record ProductRef(String code, String version) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Coordinates(BigDecimal latitude, BigDecimal longitude) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Driver(String name, Boolean licenceValid, Boolean usageAsDeclared) {}

    record CheckView(CheckCode code, CheckOutcome outcome, String message) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record DecisionView(RejectionReason reason, String reasonLabel, String motive, String decidedBy,
            Instant decidedAt) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record TransitionView(ClaimStatus from, ClaimStatus to, Instant at, String by, boolean automatic, String reason) {

        static TransitionView of(ClaimTransition transition) {
            return new TransitionView(transition.from(), transition.to(), transition.at(), transition.by(),
                    transition.automatic(), transition.reason());
        }
    }
}
