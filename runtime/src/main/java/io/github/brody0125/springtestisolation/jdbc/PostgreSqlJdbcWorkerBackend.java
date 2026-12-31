package io.github.brody0125.springtestisolation.jdbc;

import io.github.brody0125.springtestisolation.InfrastructureDescriptor;
import io.github.brody0125.springtestisolation.WorkerStore;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.testcontainers.jdbc.ConnectionUrl;
import javax.sql.DataSource;

public final class PostgreSqlJdbcWorkerBackend implements JdbcWorkerBackend {
    public static final String ID = "postgresql";

    @Override public String id() { return ID; }

    @Override public String buildWorkerJdbcUrl(WorkerStore store, String databaseName) {
        String adminUrl = store.infrastructureProperty(InfrastructureDescriptor.JDBC_URL);
        if (!adminUrl.startsWith("jdbc:tc:postgresql:")) {
            return JdbcWorkerUrls.withDatabaseName(adminUrl, databaseName);
        }
        // The Testcontainers driver caches by the full proxy URL in this JVM. Rewriting
        // that proxy URL starts another container instead of switching databases.
        try (Connection admin = store.openAdminJdbc()) {
            var metadata = admin.getMetaData();
            var parameters = ConnectionUrl.newInstance(adminUrl).getQueryParameters();
            // The PostgreSQL provider uses these raw parser values (not Spring's credentials).
            String username = parameters.getOrDefault("user", "test");
            if (!username.equals(metadata.getUserName())) {
                throw new IllegalStateException("Testcontainers PostgreSQL admin user differs from its configured provider user");
            }
            String directUrl = metadata.getURL();
            if (directUrl == null || !directUrl.startsWith("jdbc:postgresql:")) {
                throw new IllegalStateException("Testcontainers PostgreSQL did not provide a direct JDBC endpoint");
            }
            store.useWorkerJdbcCredentials(username, parameters.getOrDefault("password", "test"));
            return JdbcWorkerUrls.withDatabaseName(JdbcWorkerUrls.withoutCredentials(directUrl), databaseName);
        } catch (SQLException failure) {
            // A driver diagnostic can include URL query credentials; do not expose it here.
            throw new IllegalStateException("Cannot resolve the Testcontainers PostgreSQL endpoint (SQLState "
                    + failure.getSQLState() + ")");
        }
    }

    @Override public void createWorkerDatabase(WorkerStore store, String databaseName) throws Exception {
        boolean created = false;
        try {
            try (Connection c = store.openAdminJdbc(); Statement s = c.createStatement()) {
                s.execute("CREATE DATABASE " + quoteIdentifier(databaseName));
                created = true;
            }
            JdbcInitFunctions.afterWorkerDatabaseCreated(store);
        } catch (Exception failure) {
            if (created) {
                try { dropWorkerDatabase(store, databaseName); }
                catch (SQLException cleanup) { failure.addSuppressed(cleanup); }
            }
            throw failure;
        }
    }

    @Override public void resetWorkerData(WorkerStore store) throws Exception {
        List<String> tables = new ArrayList<>();
        try (Connection c = store.openWorkerJdbc(); Statement s = c.createStatement()) {
            try (ResultSet rows = s.executeQuery(
                    "SELECT schemaname, tablename FROM pg_tables WHERE schemaname NOT IN ('pg_catalog','information_schema') "
                            + "AND schemaname NOT LIKE 'pg!_toast%' ESCAPE '!' "
                            + "AND tablename NOT IN ('flyway_schema_history','databasechangelog','databasechangeloglock')")) {
                while (rows.next()) tables.add(quoteIdentifier(rows.getString(1)) + "." + quoteIdentifier(rows.getString(2)));
            }
            if (!tables.isEmpty()) s.execute("TRUNCATE " + String.join(",", tables) + " RESTART IDENTITY CASCADE");
        }
    }

    @Override public void dropWorkerDatabase(WorkerStore store, String databaseName) throws SQLException {
        try (Connection c = store.openAdminJdbc(); Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS " + quoteIdentifier(databaseName) + " WITH (FORCE)");
        }
    }

    @Override public void verifyDataSource(DataSource source, WorkerStore store) throws Exception {
        try (var connection = source.getConnection()) {
            if (!store.database.equals(connection.getCatalog()) || !store.jdbcUrl.equals(connection.getMetaData().getURL()))
                throw new IllegalStateException("DataSource bypasses worker database");
        }
    }

    public static String quoteIdentifier(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }
}
