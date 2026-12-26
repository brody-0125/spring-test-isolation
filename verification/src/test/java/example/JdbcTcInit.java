package example;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

public final class JdbcTcInit {
    private JdbcTcInit() {}

    public static void schemaAfterScript(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT current_database() = 'ptk_tc_admin', " +
                     "to_regclass('public.tc_script_marker') IS NOT NULL")) {
            if (!rows.next() || rows.getBoolean(1) != rows.getBoolean(2)) {
                throw new SQLException("The init script must precede the admin callback and remain admin-only");
            }
        }
        schema(connection);
    }

    public static void schema(Connection connection) throws SQLException {
        String product = connection.getMetaData().getDatabaseProductName().toLowerCase();
        try (Statement statement = connection.createStatement()) {
            if (product.contains("oracle")) {
                statement.execute("""
                        BEGIN
                          EXECUTE IMMEDIATE 'CREATE TABLE tc_init_marker (id NUMBER PRIMARY KEY, worker VARCHAR2(255) NOT NULL)';
                        EXCEPTION
                          WHEN OTHERS THEN IF SQLCODE != -955 THEN RAISE; END IF;
                        END""");
            } else {
                statement.execute("CREATE TABLE IF NOT EXISTS tc_init_marker (id INT PRIMARY KEY, worker VARCHAR(255) NOT NULL)");
            }
        }
    }
}
