package com.skyrocket.core.product.studio;

import com.skyrocket.core.support.OwnerDatabase;
import java.util.Locale;
import java.util.UUID;
import tools.jackson.databind.node.ObjectNode;

/** Produits publiés de test, partagés par les modules qui vendent (devis) : locataire neuf et « Auto Particulier Guinée ». */
public final class PublishedProducts {

    public static final String AUTO = "AUTO-PART-GN";
    public static final String AUTO_VERSION = "0.1";

    private PublishedProducts() {}

    /** Locataire neuf, sans produit. */
    public static UUID newTenant() {
        UUID id = UUID.randomUUID();
        String code = "VTE-" + id.toString().substring(0, 8).toUpperCase(Locale.ROOT);
        OwnerDatabase.execute("insert into org.tenant (id, code, name) values ('" + id + "', '" + code + "', 'Vente')");
        return id;
    }

    /** « Auto Particulier Guinée » 0.1 publiée, avec son modèle tarifaire (prime Tiers Conakry : 135 000 GNF). */
    public static void auto(UUID tenant) {
        auto(tenant, "PUBLISHED", Fixtures.autoParticulierWithPricing());
    }

    /** « Auto Particulier Guinée » 0.1 dans le statut donné, portant la définition donnée. */
    public static void auto(UUID tenant, String status, ObjectNode definition) {
        String json = Fixtures.JSON.writeValueAsString(definition).replace("'", "''");
        OwnerDatabase.execute(
                """
                insert into product.product (tenant_id, code, line_of_business, jurisdiction, name)
                values ('%s', '%s', 'AUTOMOBILE', 'GN', '{"fr": "Auto Particulier Guinée", "en": "Private Car Guinea"}')
                """.formatted(tenant, AUTO),
                """
                insert into product.product_version
                    (tenant_id, product_id, number, status, commercial_start, published_at, definition)
                select tenant_id, id, '%s', '%s', date '2027-09-01', timestamptz '2027-08-20 09:30:00+00', '%s'
                from product.product where tenant_id = '%s' and code = '%s'
                """.formatted(AUTO_VERSION, status, json, tenant, AUTO));
    }

    /** Autre version de « Auto Particulier Guinée », de même définition, publiée au moment donné dans le statut donné. */
    public static void version(UUID tenant, String number, String status, String publishedAt) {
        version(tenant, number, status, publishedAt, Fixtures.autoParticulierWithPricing());
    }

    /** Autre version d'« Auto Particulier Guinée », de la définition donnée. */
    public static void version(UUID tenant, String number, String status, String publishedAt,
            ObjectNode definition) {
        String json = Fixtures.JSON.writeValueAsString(definition).replace("'", "''");
        OwnerDatabase.execute(
                """
                insert into product.product_version
                    (tenant_id, product_id, number, status, commercial_start, published_at, definition)
                select tenant_id, id, '%s', '%s', date '2027-09-01', timestamptz '%s', '%s'
                from product.product where tenant_id = '%s' and code = '%s'
                """.formatted(number, status, publishedAt, json, tenant, AUTO));
    }

    /** Change le statut de la version 0.1 (suspension, retrait). */
    public static void setStatus(UUID tenant, String status) {
        OwnerDatabase.execute(
                """
                update product.product_version set status = '%s'
                where tenant_id = '%s' and number = '%s'
                """.formatted(status, tenant, AUTO_VERSION));
    }
}
