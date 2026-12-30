package com.skyrocket.core.org;

import com.skyrocket.core.common.tenancy.TenantContext;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Annuaire public des locataires ({@code org.tenant_directory}, sans isolation) : retrouve un locataire par son code
 * public, porté par l'adresse de l'espace client, et lit sa marque dans ce locataire. Un code mal formé est inconnu.
 */
@Service
public class TenantDirectory {

    private static final Pattern CODE = Pattern.compile("^[A-Z0-9][A-Z0-9-]{1,31}$");

    private final JdbcClient jdbc;
    private final Branding branding;

    TenantDirectory(JdbcClient jdbc, Branding branding) {
        this.jdbc = jdbc;
        this.branding = branding;
    }

    /** Tous les locataires, pour les tâches planifiées qui les parcourent un à un. */
    public List<UUID> tenantIds() {
        return jdbc.sql("select tenant_id from org.tenant_directory order by tenant_id").query(UUID.class).list();
    }

    /** Locataire de ce code public, vide s'il est inconnu ou mal formé. */
    public Optional<UUID> tenantId(String code) {
        if (code == null || !CODE.matcher(code).matches()) {
            return Optional.empty();
        }
        return jdbc.sql("select tenant_id from org.tenant_directory where code = :code")
                .param("code", code)
                .query(UUID.class)
                .optional();
    }

    /** Code public de ce locataire, vide s'il n'en a pas. */
    public Optional<String> code(UUID tenantId) {
        return jdbc.sql("select code from org.tenant_directory where tenant_id = :tenant")
                .param("tenant", tenantId)
                .query(String.class)
                .optional();
    }

    /** Marque du locataire de ce code public, vide s'il est inconnu. */
    public Optional<PublicBrand> brand(String code) {
        return tenantId(code).map(tenant -> TenantContext.callAs(tenant, () -> {
            Brand brand = branding.current();
            return new PublicBrand(tenant, code, brand.displayName(), brand.primaryColor());
        }));
    }
}
