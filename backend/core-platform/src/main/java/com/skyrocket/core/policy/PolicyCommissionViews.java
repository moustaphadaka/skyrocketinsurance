package com.skyrocket.core.policy;

import com.skyrocket.core.billing.CommissionLine;
import com.skyrocket.core.billing.CommissionViews;
import com.skyrocket.core.common.web.Link;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Vue JSON des commissions d'un contrat (contrat {@code policy.yaml}, ADR-0050). */
final class PolicyCommissionViews {

    private PolicyCommissionViews() {}

    static String commissions(UUID policyId) {
        return PolicyViews.POLICIES + "/" + policyId + "/commissions";
    }

    /** Lignes de commission du contrat visibles de l'appelant. */
    record PolicyCommissions(List<CommissionViews.LineView> items, Map<String, Link> _links) {

        static PolicyCommissions of(UUID policyId, List<CommissionLine> lines, Map<String, String> names) {
            return new PolicyCommissions(lines.stream().map(line -> CommissionViews.LineView.of(line, names::get))
                    .toList(), Map.of("self", new Link(commissions(policyId))));
        }
    }
}
