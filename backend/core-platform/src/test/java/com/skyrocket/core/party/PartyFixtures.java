package com.skyrocket.core.party;

import com.skyrocket.core.party.Party.Address;
import com.skyrocket.core.party.Party.Organization;
import com.skyrocket.core.party.Party.Person;
import com.skyrocket.core.support.OwnerDatabase;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Locataires jetables et clients types pour les tests du module {@code party}. */
final class PartyFixtures {

    private PartyFixtures() {}

    static UUID tenant() {
        UUID tenant = UUID.randomUUID();
        String code = "PTY-" + tenant.toString().substring(0, 8).toUpperCase(Locale.ROOT);
        OwnerDatabase.execute(
                "insert into org.tenant (id, code, name) values ('%s', '%s', 'Assureur %s')".formatted(tenant, code, code));
        return tenant;
    }

    static Party person(String firstName, String lastName, LocalDate birthDate, String phone) {
        return new Party(null, PartyKind.PERSON, new Person(firstName, lastName, birthDate, "M"), null,
                new Address("GN-C-KAL", "Quartier Almamya", new BigDecimal("9.509167"), new BigDecimal("-13.712222"), null),
                List.of(),
                List.of(new PartyContact(ContactKind.PHONE, phone, true, true)),
                List.of(), "fr", null, null, "agent", null, null, 0);
    }

    static Party organization(String legalName, String phone) {
        return new Party(null, PartyKind.ORGANIZATION, null, new Organization(legalName, "SARL"), null, List.of(),
                List.of(new PartyContact(ContactKind.PHONE, phone, true, false)), List.of(), "fr", null, null, "agent",
                null, null, 0);
    }

    static Party withIdentifiers(Party party, PartyIdentifier... identifiers) {
        return new Party(party.id(), party.kind(), party.person(), party.organization(), party.address(),
                List.of(identifiers), party.contacts(), party.consents(), party.preferredLanguage(), party.preferredChannel(),
                party.createdAt(),
                party.createdBy(), party.updatedAt(), party.updatedBy(), party.version());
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
