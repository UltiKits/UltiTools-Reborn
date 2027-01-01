package com.ultikits.ultitools.interfaces.impl.data.mysql;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

import javax.sql.DataSource;

import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.interfaces.impl.data.AbstractRelationalDataOperator;
import com.ultikits.ultitools.utils.ReflectionUtil;

/**
 * MySQL implementation of the data operator.
 * <p>
 * Extends the abstract relational operator, providing MySQL-specific
 * table creation with InnoDB engine and UTF-8 charset.
 *
 * @param <T> the entity type
 * @author wisdomme
 * @since 6.0.0
 */
public class MysqlDataOperator<T extends BaseDataEntity<String>> extends AbstractRelationalDataOperator<T> {

    private static final Logger LOGGER = Logger.getLogger(MysqlDataOperator.class.getName());
    private static final Set<String> WARNED_TABLES = ConcurrentHashMap.newKeySet();

    /**
     * Creates a new MySQL data operator.
     *
     * @param dataSource the MySQL data source
     * @param type the entity class
     */
    public MysqlDataOperator(DataSource dataSource, Class<T> type) {
        super(dataSource, type);
        checkTableCharset();
    }

    private void checkTableCharset() {
        try (Connection connection = dataSource.getConnection()) {
            String product = connection.getMetaData().getDatabaseProductName();
            if (!"MySQL".equalsIgnoreCase(product) && !"MariaDB".equalsIgnoreCase(product)) {
                return;
            }
            String sql = "SELECT TABLE_SCHEMA, TABLE_NAME, TABLE_COLLATION FROM information_schema.TABLES "
                    + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ?";
            queryRunner.query(connection, sql, result -> {
                if (result.next()) {
                    String table = result.getString(1) + "." + result.getString(2);
                    String collation = result.getString(3);
                    if (collation != null && !collation.startsWith("utf8mb4_") && WARNED_TABLES.add(table)) {
                        LOGGER.warning("MySQL table " + table + " uses " + collation
                                + ". Four-byte Unicode may fail. Back up the table and check index limits "
                                + "before manually converting to utf8mb4. See "
                                + "https://github.com/UltiKits/UltiTools-Reborn/blob/main/compatibility/behavior.md (#1450).");
                    }
                }
                return null;
            }, tableName);
        } catch (SQLException e) {
            LOGGER.warning("Could not check MySQL table charset for " + tableName + ": " + e.getMessage());
        }
    }

    /**
     * Compares bytes in one character set. The usual collations ignore case, accents and trailing
     * spaces, and a {@code JSON} column never equals a text value.
     *
     * @since 7.10.0
     */
    @Override
    @ApiStatus.Internal
    protected String exactTextMatch(String column) {
        return "CAST(CONVERT(" + column + " USING utf8mb4) AS BINARY) = CAST(CONVERT(? USING utf8mb4) AS BINARY)";
    }

    @Override
    protected String createTableSqlFromClazz(Class<T> type) {
        Table table = ReflectionUtil.getAnnotation(type, Table.class);
        String tableName = table.value();
        StringBuilder stringBuilder = new StringBuilder();
        stringBuilder.append("CREATE TABLE IF NOT EXISTS `").append(tableName).append("`(");
        stringBuilder.append(buildColumnDefinitions(type));
        // The default VARCHAR(255) id needs up to 1020 bytes, beyond COMPACT's 767-byte limit.
        stringBuilder.append("PRIMARY KEY (`id`))ENGINE=InnoDB ROW_FORMAT=DYNAMIC "
                + "DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_520_ci");
        return stringBuilder.toString();
    }
}
