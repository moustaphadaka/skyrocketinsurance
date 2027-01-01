package com.skyrocket.core.billing;

import com.skyrocket.core.support.OwnerDatabase;
import java.util.UUID;

/**
 * Intermédiaires des tests de commission (§5.8), dans le locataire des {@link BillingFixtures} : l'entité légale du
 * distributeur, l'organisation du code, de la nature et du nom donnés, le rattachement de l'utilisateur et la délégation
 * {@code ORGANIZATION} approuvée de l'organisation, avec sa règle d'acquisition ou sans règle.
 */
public final class CommissionFixtures {

    private CommissionFixtures() {}

    /**
     * Rattache {@code username} à l'organisation {@code code} de nature {@code kind} (créée au besoin), dont la
     * délégation approuvée depuis le 1er janvier 2026 porte la règle {@code acquisition} ({@code null} : sans règle).
     */
    public static void seller(UUID tenant, String username, String code, String kind, String name, String acquisition) {
        OwnerDatabase.execute(
                """
                insert into org.legal_entity (tenant_id, code, name, country, currency, role)
                values ('%s', 'DIST', 'Distributeur', 'GN', 'GNF', 'DISTRIBUTOR')
                on conflict do nothing
                """.formatted(tenant),
                """
                insert into org.organization (tenant_id, legal_entity_id, code, name, kind)
                select '%1$s', id, '%2$s', '%3$s', '%4$s' from org.legal_entity
                where tenant_id = '%1$s' and code = 'DIST'
                on conflict do nothing
                """.formatted(tenant, code, name, kind),
                """
                insert into org.user_account (tenant_id, username, organization_id)
                select '%1$s', '%2$s', id from org.organization where tenant_id = '%1$s' and code = '%3$s'
                on conflict (tenant_id, username) do update set organization_id = excluded.organization_id
                """.formatted(tenant, username, code),
                """
                insert into org.delegation (tenant_id, holder_type, holder, valid_from, powers, commission, status,
                                            proposed_by, decided_by, decided_at)
                values ('%s', 'ORGANIZATION', '%s', date '2026-01-01',
                        '{"products": ["AUTO-PART-GN"], "maxDiscountPercent": "25", "referralLevel": 3,
                          "canIssue": true, "canCancel": true}',
                        %s, 'APPROVED', 'adm', 'adm2', now())
                """.formatted(tenant, code,
                        acquisition == null ? "null" : "'{\"acquisition\": \"" + acquisition + "\"}'"));
    }
}
