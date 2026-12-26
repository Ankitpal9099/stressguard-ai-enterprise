package com.stressguard.shared.tenant;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DelegatingDataSource;

/**
 * Wraps the real connection pool. Each time a connection is handed out it is told who is asking
 * (see {@link TenantContext}) by writing six PostgreSQL session settings. The Row-Level Security policies
 * in V2__row_level_security.sql and V5__wellness_row_level_security.sql read those settings.
 *
 * <p>The settings are written on EVERY checkout, also when the context is empty, so a connection can never
 * carry the identity of its previous user into the next request.
 */
public final class TenantAwareDataSource extends DelegatingDataSource implements AutoCloseable {

    private static final String APPLY = "SELECT set_config('app.org', ?, false), set_config('app.platform', ?, false), "
            + "set_config('app.login_email', ?, false), set_config('app.lookup_hash', ?, false), "
            + "set_config('app.user', ?, false), set_config('app.job', ?, false)";

    public TenantAwareDataSource(DataSource pool) {
        super(pool);
    }

    @Override
    public Connection getConnection() throws SQLException {
        return apply(super.getConnection());
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        return apply(super.getConnection(username, password));
    }

    private static Connection apply(Connection connection) throws SQLException {
        TenantContext context = TenantContext.current();
        try (PreparedStatement statement = connection.prepareStatement(APPLY)) {
            statement.setString(1, context.orgId() == null ? "" : context.orgId().toString());
            statement.setString(2, context.platform() ? "on" : "");
            statement.setString(3, context.loginEmail() == null ? "" : context.loginEmail());
            statement.setString(4, context.lookupHash() == null ? "" : context.lookupHash());
            statement.setString(5, context.userId() == null ? "" : context.userId().toString());
            statement.setString(6, context.job() == null ? "" : context.job());
            statement.execute();
            if (!connection.getAutoCommit()) {
                connection.commit(); // a fresh checkout holds nothing else; this keeps the settings if a later rollback happens
            }
            return connection;
        } catch (SQLException | RuntimeException e) {
            try {
                connection.close();
            } catch (SQLException suppressed) {
                e.addSuppressed(suppressed);
            }
            throw e;
        }
    }

    @Override
    public void close() throws Exception {
        if (getTargetDataSource() instanceof AutoCloseable pool) {
            pool.close();
        }
    }
}
