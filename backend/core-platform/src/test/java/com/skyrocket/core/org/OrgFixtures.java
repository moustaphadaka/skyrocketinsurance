package com.skyrocket.core.org;

import com.skyrocket.core.support.OwnerDatabase;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Locataires jetables pour les tests de l'organisation : chacun a deux entités légales, {@code DIST}
 * (distributeur) et {@code CARR} (porteur), sans organisation.
 */
final class OrgFixtures {

    private OrgFixtures() {}

    static UUID tenant() {
        UUID tenant = UUID.randomUUID();
        String code = "ORG-" + tenant.toString().substring(0, 8).toUpperCase(Locale.ROOT);
        OwnerDatabase.execute(
                "insert into org.tenant (id, code, name) values ('%s', '%s', 'Assureur %s')".formatted(tenant, code, code),
                """
                insert into org.legal_entity (tenant_id, code, name, country, currency, role) values
                  ('%1$s', 'DIST', 'Distributeur', 'GN', 'GNF', 'DISTRIBUTOR'),
                  ('%1$s', 'CARR', 'Porteur', 'GN', 'GNF', 'CARRIER')
                """.formatted(tenant));
        return tenant;
    }

    /** Convention {@code code} du porteur CARR au distributeur DIST. */
    static void agreement(UUID tenant, String code) {
        OwnerDatabase.execute("""
                insert into org.delegation_agreement (tenant_id, code, reference, carrier_id, distributor_id, signed_on,
                                                      commission_percent, remittance_days, bordereau_frequency)
                select '%1$s', '%2$s', 'Convention %2$s', c.id, d.id, date '2026-12-01', 15, 30, 'MONTHLY'
                from org.legal_entity c join org.legal_entity d on d.tenant_id = c.tenant_id and d.code = 'DIST'
                where c.tenant_id = '%1$s' and c.code = 'CARR'
                """.formatted(tenant, code));
    }

    /** Journal du locataire, {@code action:libellé}, dans l'ordre. */
    static List<String> auditActions(UUID tenant) throws SQLException {
        List<String> actions = new ArrayList<>();
        try (Connection owner = OwnerDatabase.connect();
                ResultSet rs = owner.createStatement().executeQuery(
                        "select action, object_label from audit.entry where tenant_id = '" + tenant + "' order by sequence")) {
            while (rs.next()) {
                actions.add(rs.getString(1) + ":" + rs.getString(2));
            }
        }
        return actions;
    }
}
