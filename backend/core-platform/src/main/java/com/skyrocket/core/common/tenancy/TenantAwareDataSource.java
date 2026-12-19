package com.skyrocket.core.common.tenancy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DelegatingDataSource;

/**
 * Source de données qui transmet le locataire courant à PostgreSQL à chaque emprunt de connexion
 * (§8.6). La variable de session {@code app.tenant_id} alimente les politiques d'isolation des lignes ;
 * elle est réécrite à chaque emprunt, vide en l'absence de locataire : une connexion du pool ne garde
 * jamais le locataire de l'emprunteur précédent.
 *
 * <p>La variable est posée hors transaction : le pool doit rester en validation automatique
 * (autocommit), sinon une annulation de transaction pourrait restaurer une valeur antérieure.
 */
public class TenantAwareDataSource extends DelegatingDataSource {

    private static final String BIND_TENANT = "select set_config('app.tenant_id', ?, false)";

    public TenantAwareDataSource(DataSource target) {
        super(target);
    }

    @Override
    public Connection getConnection() throws SQLException {
        return bindTenant(super.getConnection());
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        return bindTenant(super.getConnection(username, password));
    }

    private static Connection bindTenant(Connection connection) throws SQLException {
        String tenant = TenantContext.current().map(UUID::toString).orElse("");
        try {
            if (!connection.getAutoCommit()) {
                throw new IllegalStateException(
                        "Le pool de connexions doit être en autocommit pour que le locataire soit posé de façon sûre.");
            }
            try (PreparedStatement statement = connection.prepareStatement(BIND_TENANT)) {
                statement.setString(1, tenant);
                statement.execute();
            }
            return connection;
        } catch (SQLException | RuntimeException e) {
            try {
                connection.close();
            } catch (SQLException closing) {
                e.addSuppressed(closing);
            }
            throw e;
        }
    }
}
