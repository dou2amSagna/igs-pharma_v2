package com.igspharma.common.tenant;

import org.springframework.jdbc.datasource.DelegatingDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;

/**
 * Positionne les variables de session PostgreSQL utilisées par les politiques RLS
 * ({@code app.tenant_id}, {@code app.bypass_rls}) à chaque fois qu'une connexion est
 * empruntée au pool. Une connexion réutilisée est donc toujours remise au bon contexte.
 */
public class TenantAwareDataSource extends DelegatingDataSource {

    private static final String SQL =
            "select set_config('app.tenant_id', ?, false), set_config('app.bypass_rls', ?, false)";

    public TenantAwareDataSource(DataSource target) {
        super(target);
    }

    @Override
    public Connection getConnection() throws SQLException {
        return apply(super.getConnection());
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        return apply(super.getConnection(username, password));
    }

    private Connection apply(Connection connection) throws SQLException {
        TenantContext.State state = TenantContext.get();
        UUID tenantId = state.tenantId();
        try (PreparedStatement ps = connection.prepareStatement(SQL)) {
            ps.setString(1, tenantId == null ? "" : tenantId.toString());
            ps.setString(2, state.bypassRls() ? "on" : "off");
            ps.execute();
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
        return connection;
    }
}
