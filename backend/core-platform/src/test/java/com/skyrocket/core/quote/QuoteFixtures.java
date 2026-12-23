package com.skyrocket.core.quote;

import com.skyrocket.core.product.SalePrice;
import com.skyrocket.core.product.studio.PublishedProducts;
import com.skyrocket.core.support.OwnerDatabase;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** Locataire avec « Auto Particulier Guinée » publiée, clients et devis de test. */
final class QuoteFixtures {

    static final JsonNodeFactory NODES = JsonNodeFactory.instance;
    static final LocalDate EFFECT = LocalDate.of(2027, 1, 15);

    private QuoteFixtures() {}

    static UUID tenant() {
        UUID tenant = PublishedProducts.newTenant();
        PublishedProducts.auto(tenant);
        return tenant;
    }

    /** Client personne physique du locataire, inséré par le propriétaire de la base. */
    static UUID party(UUID tenant, String firstName, String lastName) {
        UUID id = UUID.randomUUID();
        OwnerDatabase.execute(
                """
                insert into party.party (id, tenant_id, kind, first_name, last_name, search_name, created_by)
                values ('%s', '%s', 'PERSON', '%s', '%s', lower('%s %s'), 'agent')
                """.formatted(id, tenant, firstName, lastName, firstName, lastName));
        return id;
    }

    /** Saisie « Tiers Conakry » : 7 CV, essence, 5 000 000 GNF, sans antivol. */
    static Map<String, JsonNode> tiersConakry() {
        return Map.of(
                "puissanceFiscale", NODES.numberNode(7),
                "energie", NODES.stringNode("ESSENCE"),
                "zone", NODES.stringNode("CONAKRY"),
                "valeurVenale", NODES.numberNode(5000000),
                "antivol", NODES.booleanNode(false));
    }

    static Quote draft(String number, UUID party, String by) {
        return Quote.draft(number, 1, party, PublishedProducts.AUTO, PublishedProducts.AUTO_VERSION, "TIERS_PLUS",
                List.of("VOL"), tiersConakry(), EFFECT, by);
    }

    /** Prix de vente de test (montants arbitraires mais cohérents en forme). */
    static SalePrice price() {
        return new SalePrice(
                "GNF",
                "TIERS_PLUS",
                List.of(new SalePrice.SaleCoverage("RC", new BigDecimal("120000")),
                        new SalePrice.SaleCoverage("VOL", new BigDecimal("15000"))),
                new BigDecimal("135000"),
                new SalePrice.PackRef("GN", "2000.1", LocalDate.of(2000, 1, 1)),
                new SalePrice.SaleInvoice(
                        new BigDecimal("135000"),
                        new BigDecimal("5000"),
                        List.of(new SalePrice.SaleTax("TVA", Map.of("fr", "TVA", "en", "VAT"), new BigDecimal("0.18"),
                                new BigDecimal("140000"), new BigDecimal("25200"))),
                        new BigDecimal("-200"),
                        new BigDecimal("165000")),
                12,
                List.of(new SalePrice.SaleInstalment(1, EFFECT, new BigDecimal("135000"), new BigDecimal("5000"),
                        new BigDecimal("25200"), new BigDecimal("-200"), new BigDecimal("165000"))));
    }

    /** Journal du locataire, {@code action:libellé}, dans l'ordre. */
    static List<String> auditActions(UUID tenant) {
        List<String> actions = new ArrayList<>();
        try (Connection owner = OwnerDatabase.connect();
                ResultSet rs = owner.createStatement().executeQuery(
                        "select action, object_label from audit.entry where tenant_id = '" + tenant + "' order by sequence")) {
            while (rs.next()) {
                actions.add(rs.getString(1) + ":" + rs.getString(2));
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        return actions;
    }
}
