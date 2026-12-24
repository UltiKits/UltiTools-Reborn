package com.ultikits.ultitools.testkit.doubles;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.ultikits.ultitools.manager.DataScope;

/**
 * Experimental empty database for unit tests, usable by module authors and external plugin
 * developers without starting UltiTools:
 * <pre>{@code
 * try (var database = new TestDatabase()) {
 *     var service = new HomeService(database.operator(Home.class));
 *     ...
 * }
 * }</pre>
 * It is the framework's own SQLite store on a file in a new temporary folder, so conditions,
 * transactions, generated ids, entity callbacks and concurrent access behave as they do on SQLite.
 * This does not show how JSON or MySQL behaves.
 *
 * <p>All operators of one instance share one database, and so one transaction; instances are
 * separate. {@link #close()} deletes the database; one that is never closed leaves its folder behind.
 *
 * @since 7.10.0
 */
@ApiStatus.Experimental
public final class TestDatabase implements AutoCloseable {
    private static final Logger LOGGER = Logger.getLogger(TestDatabase.class.getName());

    final Path folder;
    private final SQLiteDataStore store = new SQLiteDataStore();
    private final DataScope scope;

    /** Creates an empty database. */
    public TestDatabase() {
        try {
            folder = Files.createTempDirectory("ultitools-test-database-");
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not create a folder for the test database", failure);
        }
        scope = scopeOf(folder.toFile());
    }

    private static DataScope scopeOf(File folder) {
        try {
            var factory = DataScope.class.getDeclaredMethod("forExternal", String.class, File.class, Set.class);
            factory.setAccessible(true); // NOPMD - only the framework mints scopes, and no plugin exists here to get one from
            return (DataScope) factory.invoke(null, "TestDatabase", folder, Set.of());
        } catch (ReflectiveOperationException mismatch) {
            throw new IllegalStateException("The test kit and UltiTools-API must have the same version", mismatch);
        }
    }

    /**
     * Returns the operator for an entity class, creating its table if needed.
     *
     * @param entity a class annotated with {@code @Table}
     * @param <T>    the entity type
     * @return the operator
     */
    public <T extends BaseDataEntity<String>> DataOperator<T> operator(Class<T> entity) {
        return store.getOperatorUnchecked(scope, entity);
    }

    /** Deletes the database. Its operators cannot be used afterwards. */
    @Override
    public void close() {
        store.destroyAllOperators();
        if (Files.notExists(folder)) {
            return;
        }
        try (var files = Files.list(folder)) {
            for (Path file : files.toList()) {
                Files.delete(file);
            }
            Files.delete(folder);
        } catch (IOException failure) {
            LOGGER.log(Level.WARNING, "Could not delete the test database in " + folder, failure);
        }
    }
}
