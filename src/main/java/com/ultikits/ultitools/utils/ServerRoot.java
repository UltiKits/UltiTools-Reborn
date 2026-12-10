package com.ultikits.ultitools.utils;

import java.io.File;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * Resolves the framework's server root. Without a test boot override, each consumer keeps its
 * original source: either the JVM working-directory property or the plugin data folder's
 * grandparent. They need not match, so neither is a fallback for the other.
 */
@ApiStatus.Internal
public final class ServerRoot {
    private static final AtomicReference<TestScope> TEST_SCOPE = new AtomicReference<>();

    private ServerRoot() {
    }

    /** @return the test root, or the same working-directory file used by the panel on Paper */
    public static File workingDirectory() {
        TestScope scope = TEST_SCOPE.get();
        return scope == null ? new File(System.getProperty("user.dir")) : scope.root;
    }

    /**
     * Uses the same lexical parent lookup as the credential store. Callers which used to make the
     * data folder absolute first (module file transactions) must continue to do so themselves.
     * While the test override is active, this method ignores {@code dataFolder} and returns the
     * test root instead.
     *
     * @param dataFolder the plugin's data folder
     * @return the test root or the given folder's grandparent, without normalizing the path
     */
    public static @Nullable File forDataFolder(File dataFolder) {
        TestScope scope = TEST_SCOPE.get();
        return scope == null ? dataFolder.getParentFile().getParentFile() : scope.root;
    }

    /**
     * Installs a root for the in-process test boot entry only. Acquire the scope before bootstrap
     * prepares module transactions; hold it until the plugin and its background work have shut
     * down. Close it on failed boot as well, after any partial-start cleanup. The override is
     * visible to framework worker threads and is not a server setting or a module API.
     *
     * @param root the isolated test server directory (distinct from the plugin's data folder)
     * @return the handle that owns this override
     * @throws IllegalArgumentException if the root is relative
     * @throws IllegalStateException if another test boot already holds the override
     */
    public static TestScope overrideForTestBoot(File root) {
        Objects.requireNonNull(root, "root");
        if (!root.isAbsolute()) {
            throw new IllegalArgumentException("The test server root must be absolute");
        }
        TestScope scope = new TestScope(root);
        if (!TEST_SCOPE.compareAndSet(null, scope)) {
            throw new IllegalStateException("A test server root is already active");
        }
        return scope;
    }

    /** Lifetime of one in-process test server root. */
    @ApiStatus.Internal
    public static final class TestScope implements AutoCloseable {
        private final File root;

        private TestScope(File root) {
            this.root = root;
        }

        /** Restores production resolution; closing an already closed handle does nothing. */
        @Override
        public void close() {
            TEST_SCOPE.compareAndSet(this, null);
        }
    }
}
