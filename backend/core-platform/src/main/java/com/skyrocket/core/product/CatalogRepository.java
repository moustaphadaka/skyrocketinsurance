package com.skyrocket.core.product;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Lecture du catalogue publié. Les requêtes filtrent explicitement sur le locataire, en plus de
 * l'isolation des lignes (RLS) appliquée par PostgreSQL.
 */
@Repository
class CatalogRepository {

    /** Statuts d'une version qui a été publiée et reste consultable dans le catalogue. */
    static final List<String> CATALOG_STATUSES = List.of("PUBLISHED", "SUSPENDED", "RETIRED");

    private final JdbcClient jdbc;

    CatalogRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Produits ayant une version publiée, triés par code, à partir du code qui suit {@code afterCode}. */
    List<PublishedProduct> publishedProducts(UUID tenant, String afterCode, int count) {
        return jdbc.sql(
                        """
                        select p.code, p.name ->> 'fr' as name_fr, p.name ->> 'en' as name_en,
                               p.line_of_business, p.jurisdiction,
                               v.number, v.status, v.commercial_start
                        from product.product p
                        join lateral (
                            select number, status, commercial_start
                            from product.product_version
                            where product_id = p.id and status = 'PUBLISHED'
                            order by string_to_array(number, '.')::int[] desc
                            limit 1
                        ) v on true
                        where p.tenant_id = :tenant and p.code collate "C" > :after
                        order by p.code collate "C"
                        limit :count
                        """)
                .param("tenant", tenant)
                .param("after", afterCode)
                .param("count", count)
                .query((rs, row) -> new PublishedProduct(
                        rs.getString("code"),
                        name(rs),
                        rs.getString("line_of_business"),
                        rs.getString("jurisdiction"),
                        rs.getString("number"),
                        rs.getString("status"),
                        rs.getObject("commercial_start", LocalDate.class)))
                .list();
    }

    /** Version d'un produit, si elle a été publiée. */
    Optional<PublishedVersion> publishedVersion(UUID tenant, String code, String number) {
        return jdbc.sql(
                        """
                        select p.code, p.name ->> 'fr' as name_fr, p.name ->> 'en' as name_en,
                               p.line_of_business, p.jurisdiction,
                               v.number, v.status, v.commercial_start, v.published_at
                        from product.product p
                        join product.product_version v on v.product_id = p.id
                        where p.tenant_id = :tenant and p.code = :code and v.number = :number
                          and v.status in (:statuses)
                        """)
                .param("tenant", tenant)
                .param("code", code)
                .param("number", number)
                .param("statuses", CATALOG_STATUSES)
                .query((rs, row) -> new PublishedVersion(
                        rs.getString("code"),
                        name(rs),
                        rs.getString("line_of_business"),
                        rs.getString("jurisdiction"),
                        rs.getString("number"),
                        rs.getString("status"),
                        rs.getObject("commercial_start", LocalDate.class),
                        Optional.ofNullable(rs.getObject("published_at", OffsetDateTime.class))
                                .map(OffsetDateTime::toInstant)
                                .orElse(null)))
                .optional();
    }

    private static LocalizedText name(ResultSet rs) throws SQLException {
        return new LocalizedText(rs.getString("name_fr"), rs.getString("name_en"));
    }

    record PublishedProduct(
            String code,
            LocalizedText name,
            String lineOfBusiness,
            String jurisdiction,
            String versionNumber,
            String versionStatus,
            LocalDate commercialStart) {}

    record PublishedVersion(
            String code,
            LocalizedText name,
            String lineOfBusiness,
            String jurisdiction,
            String number,
            String status,
            LocalDate commercialStart,
            Instant publishedAt) {}
}
