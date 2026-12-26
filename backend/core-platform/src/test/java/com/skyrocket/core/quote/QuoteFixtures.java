package com.skyrocket.core.quote;

import com.skyrocket.core.product.LocalizedText;
import com.skyrocket.core.product.SalePrice;
import com.skyrocket.core.product.studio.Fixtures;
import com.skyrocket.core.product.studio.PublishedProducts;
import com.skyrocket.core.support.OwnerDatabase;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** Locataire avec « Auto Particulier Guinée » publiée, clients et devis de test (aussi pour les modules qui lisent les devis). */
public final class QuoteFixtures {

    static final JsonNodeFactory NODES = JsonNodeFactory.instance;
    static final LocalDate EFFECT = LocalDate.of(2027, 1, 15);

    private QuoteFixtures() {}

    public static UUID tenant() {
        UUID tenant = PublishedProducts.newTenant();
        PublishedProducts.auto(tenant);
        return tenant;
    }

    /**
     * Locataire dont « Auto Particulier Guinée » porte la remise (remise, de -20 à 0 %), la durée, le fractionnement et
     * les règles : renvoi de niveau 2 au-delà de 150 000 000 GNF, exclusion au-delà de 40 CV, avertissement sans
     * antivol au-delà de 50 000 000 GNF.
     */
    static UUID tenantWithRules() {
        UUID tenant = PublishedProducts.newTenant();
        PublishedProducts.auto(tenant, "PUBLISHED", Fixtures.withRules(Fixtures.autoParticulierWithTerm()));
        return tenant;
    }

    /** Délégation personnelle approuvée sur AUTO-PART-GN : remise maximale et niveau de renvoi. */
    static void delegate(UUID tenant, String username, int maxDiscountPercent, int referralLevel) {
        OwnerDatabase.execute(
                """
                insert into org.delegation (tenant_id, holder_type, holder, valid_from, powers, status, proposed_by,
                                            decided_by, decided_at)
                values ('%s', 'USER', '%s', date '2026-01-01',
                        '{"products": ["AUTO-PART-GN"], "maxSumInsured": null, "maxDiscountPercent": "%d",
                          "referralLevel": %d, "canIssue": true, "canCancel": false, "maxClaimPayment": "0"}',
                        'APPROVED', 'adm', 'adm2', now())
                """.formatted(tenant, username, maxDiscountPercent, referralLevel));
    }

    /** Saisie du produit à règles : puissance, valeur vénale et remise données, essence, Conakry, sans antivol. */
    static Map<String, JsonNode> risk(int horsePower, long marketValue, int discount) {
        Map<String, JsonNode> inputs = new LinkedHashMap<>();
        inputs.put("puissanceFiscale", NODES.numberNode(horsePower));
        inputs.put("energie", NODES.stringNode("ESSENCE"));
        inputs.put("zone", NODES.stringNode("CONAKRY"));
        inputs.put("valeurVenale", NODES.numberNode(marketValue));
        inputs.put("antivol", NODES.booleanNode(false));
        inputs.put("remise", NODES.numberNode(discount));
        inputs.put("dureeMois", NODES.numberNode(12));
        inputs.put("fractionnement", NODES.stringNode("ANNUEL"));
        return inputs;
    }

    /** Tâches du locataire, « TYPE ÉTAT ISSUE FILE LIEN », dans l'ordre de création. */
    public static List<String> tasks(UUID tenant) {
        List<String> tasks = new ArrayList<>();
        try (Connection owner = OwnerDatabase.connect();
                ResultSet rs = owner.createStatement().executeQuery(
                        "select kind, status, coalesce(outcome, '-'), queue, link from task.task where tenant_id = '"
                                + tenant + "' order by created_at, id")) {
            while (rs.next()) {
                tasks.add(rs.getString(1) + " " + rs.getString(2) + " " + rs.getString(3) + " " + rs.getString(4) + " "
                        + rs.getString(5));
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        return tasks;
    }

    /** Client personne physique du locataire, inséré par le propriétaire de la base. */
    public static UUID party(UUID tenant, String firstName, String lastName) {
        UUID id = UUID.randomUUID();
        OwnerDatabase.execute(
                """
                insert into party.party (id, tenant_id, kind, first_name, last_name, search_name, created_by)
                values ('%s', '%s', 'PERSON', '%s', '%s', lower('%s %s'), 'agent')
                """.formatted(id, tenant, firstName, lastName, firstName, lastName));
        return id;
    }

    /** Téléphone du client, principal ou non, joignable ou non par WhatsApp. */
    public static void phone(UUID tenant, UUID party, String number, boolean primary, boolean whatsapp) {
        OwnerDatabase.execute(
                """
                insert into party.contact (tenant_id, party_id, position, kind, value, is_primary, whatsapp)
                values ('%s', '%s', (select count(*) from party.contact where party_id = '%s'), 'PHONE', '%s', %s, %s)
                """.formatted(tenant, party, party, number, primary, whatsapp));
    }

    /** Saisie « Tiers Conakry » : 7 CV, essence, 5 000 000 GNF, sans antivol. */
    public static Map<String, JsonNode> tiersConakry() {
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

    /** Prix de test avec un renvoi de niveau 2 et un avertissement déclenchés. */
    static SalePrice priceWithRules() {
        SalePrice price = price();
        return new SalePrice(price.currency(), price.plan(), price.coverages(), price.netPremium(), price.pack(),
                price.invoice(), price.termMonths(), price.schedule(), List.of(
                        new SalePrice.SaleRule("VALEUR_ELEVEE", "REFERRAL", new LocalizedText(
                                "Valeur vénale supérieure à 150 000 000 GNF.", "Market value above GNF 150,000,000."), 2),
                        new SalePrice.SaleRule("SANS_ANTIVOL", "WARNING", new LocalizedText(
                                "Véhicule de valeur sans antivol homologué.",
                                "Valuable vehicle without an approved anti-theft device."), null)));
    }

    /** Journal du locataire, {@code action:libellé}, dans l'ordre. */
    public static List<String> auditActions(UUID tenant) {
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
