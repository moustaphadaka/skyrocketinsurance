package com.skyrocket.core.org;

import com.skyrocket.core.support.OwnerDatabase;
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
}
