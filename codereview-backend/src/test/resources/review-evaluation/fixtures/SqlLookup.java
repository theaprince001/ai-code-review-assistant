import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

class SqlLookup {
    void find(Connection connection, String email) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            ResultSet result = statement.executeQuery(
                    "SELECT id FROM users WHERE email = '" + email + "'");
        }
    }
}
