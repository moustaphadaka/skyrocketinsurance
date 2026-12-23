package com.skyrocket.core.org;

import com.skyrocket.core.common.tenancy.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Organisation du locataire courant (schéma {@code org}, isolé par locataire). */
@Repository
class OrgRepository {

    private static final String ORGANIZATION_COLUMNS = """
            select o.id, o.code, o.name, o.kind, e.code as legal_entity, p.code as parent, o.status, o.version
            from org.organization o
            join org.legal_entity e on e.id = o.legal_entity_id
            left join org.organization p on p.id = o.parent_id
            """;

    private final JdbcClient jdbc;

    OrgRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<LegalEntity> legalEntities() {
        return jdbc.sql("select id, code, name, country, currency, role from org.legal_entity order by code")
                .query((rs, row) -> legalEntity(rs))
                .list();
    }

    Optional<LegalEntity> legalEntity(String code) {
        return jdbc.sql("select id, code, name, country, currency, role from org.legal_entity where code = :code")
                .param("code", code)
                .query((rs, row) -> legalEntity(rs))
                .optional();
    }

    /** Toutes les organisations du locataire, par code. */
    List<Organization> organizations() {
        return jdbc.sql(ORGANIZATION_COLUMNS + " order by o.code").query((rs, row) -> organization(rs)).list();
    }

    Optional<Organization> organization(String code) {
        return jdbc.sql(ORGANIZATION_COLUMNS + " where o.code = :code")
                .param("code", code)
                .query((rs, row) -> organization(rs))
                .optional();
    }

    /** Crée l'organisation (entité et parent désignés par leur code) ; {@code DuplicateKeyException} si le code est pris. */
    Organization insert(Organization organization) {
        jdbc.sql("""
                        insert into org.organization (tenant_id, legal_entity_id, parent_id, code, name, kind, status)
                        select :tenant, e.id, (select id from org.organization where code = :parent), :code, :name, :kind,
                               :status
                        from org.legal_entity e
                        where e.code = :legalEntity
                        """)
                .param("tenant", TenantContext.require())
                .param("parent", organization.parent())
                .param("code", organization.code())
                .param("name", organization.name())
                .param("kind", organization.kind().name())
                .param("status", organization.status().name())
                .param("legalEntity", organization.legalEntity())
                .update();
        return organization(organization.code()).orElseThrow();
    }

    /** Nom, parent et statut ; {@code OptimisticLockingFailureException} si la version a changé. */
    Organization update(Organization organization, long expectedVersion) {
        int updated = jdbc.sql("""
                        update org.organization
                        set name = :name, status = :status, version = version + 1,
                            parent_id = (select p.id from org.organization p where p.code = :parent)
                        where code = :code and version = :version
                        """)
                .param("name", organization.name())
                .param("status", organization.status().name())
                .param("parent", organization.parent())
                .param("code", organization.code())
                .param("version", expectedVersion)
                .update();
        if (updated == 0) {
            throw new OptimisticLockingFailureException("Organisation " + organization.code() + " modifiée entre-temps");
        }
        return organization(organization.code()).orElseThrow();
    }

    /** Nom du locataire courant. */
    String tenantName() {
        return jdbc.sql("select name from org.tenant").query(String.class).single();
    }

    Optional<Brand> brand() {
        return jdbc.sql("select display_name, primary_color, version from org.brand")
                .query((rs, row) -> new Brand(rs.getString(1), rs.getString(2), rs.getLong(3)))
                .optional();
    }

    /** Crée la marque (version attendue 0) ou la remplace ; {@code OptimisticLockingFailureException} sinon. */
    Brand saveBrand(Brand brand, long expectedVersion) {
        int saved = expectedVersion == 0
                ? jdbc.sql("""
                                insert into org.brand (tenant_id, display_name, primary_color) values (:tenant, :name, :color)
                                on conflict (tenant_id) do nothing
                                """)
                        .param("tenant", TenantContext.require())
                        .param("name", brand.displayName())
                        .param("color", brand.primaryColor())
                        .update()
                : jdbc.sql("""
                                update org.brand
                                set display_name = :name, primary_color = :color, version = version + 1, updated_at = now()
                                where version = :version
                                """)
                        .param("name", brand.displayName())
                        .param("color", brand.primaryColor())
                        .param("version", expectedVersion)
                        .update();
        if (saved == 0) {
            throw new OptimisticLockingFailureException("Marque modifiée entre-temps");
        }
        return brand().orElseThrow();
    }

    /** Rattachements : nom d'utilisateur vers code d'organisation. */
    Map<String, String> attachments() {
        Map<String, String> attachments = new LinkedHashMap<>();
        jdbc.sql("""
                        select u.username, o.code from org.user_account u join org.organization o on o.id = u.organization_id
                        order by u.username
                        """)
                .query(rs -> {
                    attachments.put(rs.getString(1), rs.getString(2));
                });
        return attachments;
    }

    Optional<String> attachment(String username) {
        return jdbc.sql("""
                        select o.code from org.user_account u join org.organization o on o.id = u.organization_id
                        where u.username = :username
                        """)
                .param("username", username)
                .query(String.class)
                .optional();
    }

    /** Rattache l'utilisateur à l'organisation, en remplaçant son rattachement précédent. */
    void attach(String username, String organization) {
        jdbc.sql("""
                        insert into org.user_account (tenant_id, username, organization_id)
                        select :tenant, :username, id from org.organization where code = :organization
                        on conflict (tenant_id, username)
                        do update set organization_id = excluded.organization_id, attached_at = now()
                        """)
                .param("tenant", TenantContext.require())
                .param("username", username)
                .param("organization", organization)
                .update();
    }

    private static LegalEntity legalEntity(ResultSet rs) throws SQLException {
        return new LegalEntity(rs.getObject("id", java.util.UUID.class), rs.getString("code"), rs.getString("name"),
                rs.getString("country"), rs.getString("currency"), EntityRole.valueOf(rs.getString("role")));
    }

    private static Organization organization(ResultSet rs) throws SQLException {
        return new Organization(rs.getObject("id", java.util.UUID.class), rs.getString("code"), rs.getString("name"),
                OrganizationKind.valueOf(rs.getString("kind")), rs.getString("legal_entity"), rs.getString("parent"),
                OrganizationStatus.valueOf(rs.getString("status")), rs.getLong("version"));
    }
}
