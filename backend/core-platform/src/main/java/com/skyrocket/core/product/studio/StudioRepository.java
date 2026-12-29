package com.skyrocket.core.product.studio;

import com.skyrocket.core.product.LocalizedText;
import com.skyrocket.core.product.studio.lifecycle.StudioAction;
import com.skyrocket.core.product.studio.lifecycle.VersionStatus;
import com.skyrocket.kernel.money.CurrencyCode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Produits et versions de l'atelier. Les requêtes filtrent explicitement sur le locataire, en plus de
 * l'isolation des lignes (RLS) appliquée par PostgreSQL.
 */
@Repository
class StudioRepository {

    private static final String SELECT_VERSION =
            """
            select v.id, v.product_id, p.code, p.name ->> 'fr' as name_fr, p.name ->> 'en' as name_en,
                   p.line_of_business, p.jurisdiction, p.currency, p.third_party_carrier,
                   v.number, v.status, v.definition::text as definition, v.fingerprint,
                   v.created_by, v.created_by_name, v.submitted_by,
                   v.legal_approved_by, v.legal_approved_by_name, v.legal_approved_at, v.legal_fingerprint,
                   v.carrier_approved_by, v.carrier_approved_by_name, v.carrier_approved_at, v.carrier_fingerprint,
                   v.commercial_start, v.published_at, v.status_changed_at, v.version
            from product.product_version v
            join product.product p on p.id = v.product_id
            """;

    private final JdbcClient jdbc;

    StudioRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<VersionRow> version(UUID tenant, String code, String number) {
        return jdbc.sql(SELECT_VERSION + " where p.tenant_id = :tenant and p.code = :code and v.number = :number")
                .param("tenant", tenant)
                .param("code", code)
                .param("number", number)
                .query((rs, row) -> versionRow(rs))
                .optional();
    }

    /**
     * Versions du locataire triées par code de produit puis numéro, après la position {@code after}
     * (exclue) ; filtres facultatifs sur les statuts et le produit.
     */
    List<VersionRow> versions(UUID tenant, Position after, Set<VersionStatus> statuses, String product, int count) {
        StringBuilder sql = new StringBuilder(SELECT_VERSION)
                .append(
                        """
                         where p.tenant_id = :tenant
                           and (p.code collate "C" > :afterCode
                                or (p.code = :afterCode
                                    and string_to_array(v.number, '.')::int[] > array[:afterMajor, :afterMinor]))
                        """);
        if (!statuses.isEmpty()) {
            sql.append(" and v.status in (:statuses)");
        }
        if (product != null) {
            sql.append(" and p.code = :product");
        }
        sql.append(" order by p.code collate \"C\", string_to_array(v.number, '.')::int[] limit :count");
        JdbcClient.StatementSpec statement = jdbc.sql(sql.toString())
                .param("tenant", tenant)
                .param("afterCode", after.code())
                .param("afterMajor", after.major())
                .param("afterMinor", after.minor())
                .param("count", count);
        if (!statuses.isEmpty()) {
            statement = statement.param("statuses", statuses.stream().map(Enum::name).toList());
        }
        if (product != null) {
            statement = statement.param("product", product);
        }
        return statement.query((rs, row) -> versionRow(rs)).list();
    }

    /** Numéro de la version publiée la plus récemment publiée du produit (à égalité, le plus grand numéro). */
    Optional<String> latestPublished(UUID tenant, String code) {
        return jdbc.sql(
                        """
                        select v.number
                        from product.product_version v
                        join product.product p on p.id = v.product_id
                        where p.tenant_id = :tenant and p.code = :code and v.status = 'PUBLISHED'
                        order by v.published_at desc, string_to_array(v.number, '.')::int[] desc
                        limit 1
                        """)
                .param("tenant", tenant)
                .param("code", code)
                .query(String.class)
                .optional();
    }

    Optional<UUID> productId(UUID tenant, String code) {
        return jdbc.sql("select id from product.product where tenant_id = :tenant and code = :code")
                .param("tenant", tenant)
                .param("code", code)
                .query(UUID.class)
                .optional();
    }

    /** @throws org.springframework.dao.DuplicateKeyException si le code est déjà pris dans le locataire */
    UUID insertProduct(UUID tenant, NewProduct product) {
        return jdbc.sql(
                        """
                        insert into product.product
                            (tenant_id, code, line_of_business, jurisdiction, name, currency, third_party_carrier)
                        values (:tenant, :code, :lineOfBusiness, :jurisdiction, cast(:name as jsonb), :currency, :carrier)
                        returning id
                        """)
                .param("tenant", tenant)
                .param("code", product.code())
                .param("lineOfBusiness", product.lineOfBusiness())
                .param("jurisdiction", product.jurisdiction())
                .param("name", product.nameJson())
                .param("currency", product.currency().name())
                .param("carrier", product.thirdPartyCarrier())
                .query(UUID.class)
                .single();
    }

    /**
     * @throws org.springframework.dao.DuplicateKeyException si le numéro existe déjà ou si le produit a
     *     déjà une version ouverte
     */
    UUID insertDraft(UUID tenant, UUID productId, String number, String definition, String createdBy, String createdByName) {
        return jdbc.sql(
                        """
                        insert into product.product_version
                            (tenant_id, product_id, number, status, definition, created_by, created_by_name)
                        values (:tenant, :product, :number, 'DRAFT', cast(:definition as jsonb), :createdBy, :createdByName)
                        returning id
                        """)
                .param("tenant", tenant)
                .param("product", productId)
                .param("number", number)
                .param("definition", definition)
                .param("createdBy", createdBy)
                .param("createdByName", createdByName)
                .query(UUID.class)
                .single();
    }

    /** Numéro de la version ouverte (en conception ou en cours de visa) du produit, s'il y en a une. */
    Optional<String> openVersion(UUID tenant, UUID productId) {
        return jdbc.sql(
                        """
                        select number from product.product_version
                        where tenant_id = :tenant and product_id = :product
                          and status in ('DRAFT', 'SUBMITTED', 'CHANGES_REQUESTED', 'LEGALLY_APPROVED', 'CARRIER_APPROVED')
                        """)
                .param("tenant", tenant)
                .param("product", productId)
                .query(String.class)
                .optional();
    }

    /** Plus grand numéro de version du produit. */
    Optional<String> highestNumber(UUID tenant, UUID productId) {
        return jdbc.sql(
                        """
                        select number from product.product_version
                        where tenant_id = :tenant and product_id = :product
                        order by string_to_array(number, '.')::int[] desc
                        limit 1
                        """)
                .param("tenant", tenant)
                .param("product", productId)
                .query(String.class)
                .optional();
    }

    /**
     * Remplace la définition si la version n'a pas changé depuis la lecture ; l'empreinte figée est
     * effacée. Renvoie faux si une autre écriture est passée entre-temps.
     */
    boolean updateDefinition(UUID tenant, UUID versionId, long expectedVersion, String definition) {
        return jdbc.sql(
                        """
                        update product.product_version
                        set definition = cast(:definition as jsonb), fingerprint = null, version = version + 1
                        where tenant_id = :tenant and id = :id and version = :expected
                        """)
                .param("tenant", tenant)
                .param("id", versionId)
                .param("expected", expectedVersion)
                .param("definition", definition)
                .update() == 1;
    }

    /**
     * Applique une transition si la version n'a pas changé depuis la lecture : nouveau statut et effets
     * propres à l'action (empreinte figée, visa, effacement des visas, dates de publication). Renvoie faux
     * si une autre écriture est passée entre-temps.
     */
    boolean transition(UUID tenant, UUID versionId, long expectedVersion, Transition transition) {
        List<String> sets = new ArrayList<>(List.of("status = :target", "status_changed_at = now()", "version = version + 1"));
        switch (transition.action()) {
            case SUBMIT -> sets.addAll(List.of("fingerprint = :fingerprint", "submitted_by = :subject"));
            case APPROVE_LEGAL -> sets.addAll(List.of(
                    "legal_approved_by = :subject",
                    "legal_approved_by_name = :name",
                    "legal_approved_at = now()",
                    "legal_fingerprint = :fingerprint"));
            case APPROVE_CARRIER -> sets.addAll(List.of(
                    "carrier_approved_by = :subject",
                    "carrier_approved_by_name = :name",
                    "carrier_approved_at = now()",
                    "carrier_fingerprint = :fingerprint"));
            case REQUEST_LEGAL_CHANGES, REQUEST_CARRIER_CHANGES -> sets.addAll(List.of(
                    "legal_approved_by = null",
                    "legal_approved_by_name = null",
                    "legal_approved_at = null",
                    "legal_fingerprint = null",
                    "carrier_approved_by = null",
                    "carrier_approved_by_name = null",
                    "carrier_approved_at = null",
                    "carrier_fingerprint = null"));
            case PUBLISH -> sets.addAll(List.of("commercial_start = :commercialStart", "published_at = now()"));
            default -> {}
        }
        return jdbc.sql("update product.product_version set " + String.join(", ", sets)
                        + " where tenant_id = :tenant and id = :id and version = :expected")
                .param("tenant", tenant)
                .param("id", versionId)
                .param("expected", expectedVersion)
                .param("target", transition.target().name())
                .param("fingerprint", transition.fingerprint())
                .param("subject", transition.subject())
                .param("name", transition.name())
                .param("commercialStart", transition.commercialStart())
                .update() == 1;
    }

    /** Le nom du produit, lu par le catalogue, devient celui de la version publiée. */
    void renameProductAfter(UUID tenant, UUID versionId) {
        jdbc.sql(
                        """
                        update product.product p set name = v.definition -> 'name'
                        from product.product_version v
                        where v.tenant_id = :tenant and v.id = :id and p.id = v.product_id
                          and v.definition -> 'name' ->> 'fr' is not null
                        """)
                .param("tenant", tenant)
                .param("id", versionId)
                .update();
    }

    private static VersionRow versionRow(ResultSet rs) throws SQLException {
        return new VersionRow(
                rs.getObject("id", UUID.class),
                rs.getObject("product_id", UUID.class),
                rs.getString("code"),
                new LocalizedText(rs.getString("name_fr"), rs.getString("name_en")),
                rs.getString("line_of_business"),
                rs.getString("jurisdiction"),
                CurrencyCode.valueOf(rs.getString("currency")),
                rs.getBoolean("third_party_carrier"),
                rs.getString("number"),
                VersionStatus.valueOf(rs.getString("status")),
                rs.getString("definition"),
                rs.getString("fingerprint"),
                rs.getString("created_by"),
                rs.getString("created_by_name"),
                rs.getString("submitted_by"),
                new Approval(
                        rs.getString("legal_approved_by"),
                        rs.getString("legal_approved_by_name"),
                        instant(rs, "legal_approved_at"),
                        rs.getString("legal_fingerprint")),
                new Approval(
                        rs.getString("carrier_approved_by"),
                        rs.getString("carrier_approved_by_name"),
                        instant(rs, "carrier_approved_at"),
                        rs.getString("carrier_fingerprint")),
                rs.getObject("commercial_start", LocalDate.class),
                instant(rs, "published_at"),
                instant(rs, "status_changed_at"),
                rs.getLong("version"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    /** Position dans la liste des versions : code du produit et numéro (exclus). */
    record Position(String code, int major, int minor) {

        static final Position START = new Position("", 0, 0);

        /** Clé de curseur : {@code AUTO-PART-GN 1.0}. */
        String key() {
            return code + " " + major + "." + minor;
        }

        /** @throws IllegalArgumentException si la clé est mal formée */
        static Position parse(String key) {
            int space = key.indexOf(' ');
            if (space < 1) {
                throw new IllegalArgumentException(key);
            }
            VersionNumber number = VersionNumber.parse(key.substring(space + 1));
            return new Position(key.substring(0, space), number.major(), number.minor());
        }
    }

    /**
     * Transition à appliquer : action, statut d'arrivée, empreinte courante, auteur (sujet et nom), date de
     * début de commercialisation pour une publication.
     */
    record Transition(
            StudioAction action,
            VersionStatus target,
            String fingerprint,
            String subject,
            String name,
            LocalDate commercialStart) {}

    record NewProduct(
            String code,
            String lineOfBusiness,
            String jurisdiction,
            CurrencyCode currency,
            String nameJson,
            boolean thirdPartyCarrier) {}

    /** Visa : sujet et nom de son auteur, date, empreinte visée ; tout à {@code null} s'il n'a pas été donné. */
    record Approval(String by, String byName, Instant at, String fingerprint) {}

    record VersionRow(
            UUID id,
            UUID productId,
            String code,
            LocalizedText productName,
            String lineOfBusiness,
            String jurisdiction,
            CurrencyCode currency,
            boolean thirdPartyCarrier,
            String number,
            VersionStatus status,
            String definition,
            String fingerprint,
            String createdBy,
            String createdByName,
            String submittedBy,
            Approval legal,
            Approval carrier,
            LocalDate commercialStart,
            Instant publishedAt,
            Instant statusChangedAt,
            long version) {

        String label() {
            return code + " " + number;
        }
    }
}
