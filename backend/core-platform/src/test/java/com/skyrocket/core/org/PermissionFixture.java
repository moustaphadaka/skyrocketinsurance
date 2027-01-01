package com.skyrocket.core.org;

import com.skyrocket.core.common.tenancy.TenantContext;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;

/**
 * Locataire des tests « puis-je ? » :
 *
 * <ul>
 *   <li>convention CONV-1 du porteur CARR au distributeur DIST : AUTO-PART-GN et MRH-GN, capital 500 M, remise 15 %,
 *       renvoi 2, émission et résiliation, règlement 50 M ;
 *   <li>SIEGE (DIST), sans délégation, avec AG-1 (300 M, remise 10 %, renvoi 1, émission, sans résiliation), AG-2
 *       (sans délégation) et CO-1 (courtier, sans émission) ; P-SIEGE (CARR, entité sans convention, capital sans
 *       limite) ;
 *   <li>rattachements : admin → SIEGE, agent → AG-1, agent2 → AG-2, courtier → CO-1, porteur → P-SIEGE.
 * </ul>
 */
final class PermissionFixture {

    static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);
    static final Set<String> BOTH = Set.of("AUTO-PART-GN", "MRH-GN");

    final UUID tenant;
    final String suffix;
    private final OrgRepository org;
    private final DelegationRepository delegations;

    PermissionFixture(OrgRepository org, DelegationRepository delegations) {
        this.org = org;
        this.delegations = delegations;
        this.tenant = OrgFixtures.tenant();
        this.suffix = tenant.toString().substring(0, 8);
        OrgFixtures.agreement(tenant, "CONV-1");
        TenantContext.callAs(tenant, () -> {
            organization("SIEGE", OrganizationKind.HEAD_OFFICE, "DIST", null);
            organization("AG-1", OrganizationKind.GENERAL_AGENT, "DIST", "SIEGE");
            organization("AG-2", OrganizationKind.AGENCY, "DIST", "SIEGE");
            organization("CO-1", OrganizationKind.BROKER, "DIST", "SIEGE");
            organization("P-SIEGE", OrganizationKind.HEAD_OFFICE, "CARR", null);
            org.attach(user("admin"), "SIEGE");
            org.attach(user("agent"), "AG-1");
            org.attach(user("agent2"), "AG-2");
            org.attach(user("courtier"), "CO-1");
            org.attach(user("porteur"), "P-SIEGE");
            return null;
        });
        approve(HolderType.AGREEMENT, "CONV-1", TODAY, new Powers(BOTH, amount("500000000"), amount("15"), 2, true, true,
                amount("50000000")));
        approve(HolderType.ORGANIZATION, "AG-1", TODAY, new Powers(BOTH, amount("300000000"), amount("10"), 1, true,
                false, amount("0")));
        approve(HolderType.ORGANIZATION, "CO-1", TODAY, new Powers(BOTH, null, amount("0"), 0, false, false, amount("0")));
        approve(HolderType.ORGANIZATION, "P-SIEGE", TODAY, new Powers(BOTH, null, null, 3, true, true, null));
    }

    String user(String name) {
        return name + "-" + suffix;
    }

    void approve(HolderType type, String holder, LocalDate validFrom, Powers powers) {
        TenantContext.callAs(tenant, () -> {
            Delegation proposed = delegations.insert(type, holder, validFrom, powers, null, "adm");
            return delegations.decide(proposed.id(), DelegationStatus.APPROVED, "adm2", null, null).orElseThrow();
        });
    }

    /** Ferme une organisation, comme l'administrateur le ferait par l'API. */
    void close(String code) {
        TenantContext.callAs(tenant, () -> {
            Organization current = org.organization(code).orElseThrow();
            return org.update(new Organization(current.id(), code, current.name(), current.kind(), current.legalEntity(),
                    current.parent(), OrganizationStatus.CLOSED, current.version()), current.version());
        });
    }

    private void organization(String code, OrganizationKind kind, String entity, String parent) {
        org.insert(new Organization(null, code, code, kind, entity, parent, OrganizationStatus.ACTIVE, 0));
    }

    static java.math.BigDecimal amount(String value) {
        return new java.math.BigDecimal(value);
    }
}
