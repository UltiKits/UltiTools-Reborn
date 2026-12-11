package com.ultikits.ultitools.abstracts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.config.ConfigOwnerStubs;
import com.ultikits.ultitools.config.convert.ConverterRegistry;
import com.ultikits.ultitools.config.document.ConfigDocument;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigEntityDependencyTest {
    @TempDir Path directory;

    @Test
    void registryLookupUsesTheCurrentOwnerAtEachCall() {
        AbstractConfigEntity entity = new AbstractConfigEntity("config.yml") {};
        var first = ConfigOwnerStubs.plugin(new Object(), "First owner", directory);
        var second = ConfigOwnerStubs.plugin(new Object(), "Second owner", directory);
        var firstRegistry = new ConverterRegistry(null);
        var secondRegistry = new ConverterRegistry(null);
        var registries = Map.of(first, firstRegistry, second, secondRegistry);
        var lookups = new AtomicInteger();
        var settings = new ConfigEntitySettings(entity, owner -> {
            lookups.incrementAndGet();
            assertThat(owner).isSameAs(entity.configOwner);
            return registries.get(owner);
        }, Logger.getAnonymousLogger());

        assertThat(lookups.get()).isZero();
        entity.configOwner = first;
        assertThat(settings.registry()).isSameAs(firstRegistry);
        entity.configOwner = second;
        assertThat(settings.registry()).isSameAs(secondRegistry);
        assertThat(lookups.get()).isEqualTo(2);
    }

    @Test
    void operatorWriteConsultsTheInjectedThreadGateBeforeValidatingEntries() {
        AbstractConfigEntity entity = new AbstractConfigEntity("config.yml") {};
        entity.configOwner = ConfigOwnerStubs.plugin(new Object(), "Write fixture", directory);
        var checks = new AtomicInteger();
        var writes = new ConfigEntityWrites(entity, (owner, path) -> { throw new AssertionError("Unexpected read"); },
                (owner, path, owned, expected, edit, prepareFailureHandler) -> { throw new AssertionError("Unexpected write"); },
                (owner, operation) -> {
                    checks.incrementAndGet();
                    assertThat(owner).isSameAs(entity.configOwner);
                    assertThat(operation).isEqualTo("saveOperatorChange config.yml");
                    assertThat(Thread.holdsLock(entity)).isFalse();
                    return false;
                }, Logger.getAnonymousLogger(), () -> { throw new AssertionError("Unexpected refusal logger lookup"); });

        assertThatThrownBy(writes::saveOperatorChange)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("requires the server thread");
        assertThat(checks.get()).isEqualTo(1);
    }

    @Test
    void loadingUsesInjectedStartupReadAndWriteButReloadReadsDisk() throws IOException {
        var entity = new StartupEntity();
        entity.configOwner = ConfigOwnerStubs.plugin(new Object(), "Loading fixture", directory);
        Path file = Files.writeString(directory.resolve("config.yml"), "configured: disk\ndefaulted: on disk\n");
        var projected = ConfigDocument.loadForStartup(file, "configured: projected\n".getBytes(StandardCharsets.UTF_8));
        var calls = new ArrayList<String>();
        var loading = new ConfigEntityLoading(entity, (owner, path) -> {
            assertThat(owner).isSameAs(entity.configOwner);
            assertThat(path).isEqualTo(file);
            calls.add("read");
            return projected;
        }, (owner, path, owned, expected, edit, prepareFailureHandler) -> {
            assertThat(owner).isSameAs(entity.configOwner);
            assertThat(path).isEqualTo(file);
            assertThat(expected).isEqualTo(projected.fingerprint());
            var candidate = ConfigDocument.empty();
            edit.accept(candidate);
            assertThat(candidate.get(List.of("defaulted"))).isEqualTo("default");
            calls.add("write");
            return null;
        }, Logger.getAnonymousLogger());

        loading.load(true);

        assertThat(calls).containsExactly("read", "write");
        assertThat(entity.configured).isEqualTo("projected");
        assertThat(entity.defaulted).isEqualTo("default");

        loading.load(false);

        assertThat(calls).containsExactly("read", "write");
        assertThat(entity.configured).isEqualTo("disk");
    }

    @Test
    void commentRewriteUsesInjectedWriterOnlyAtStartup() throws IOException {
        AbstractConfigEntity entity = new AbstractConfigEntity("config.yml") {};
        entity.configOwner = ConfigOwnerStubs.plugin(new Object(), "Comments fixture", directory);
        Path file = Files.writeString(directory.resolve("config.yml"), "# Operator comment\nvalue: disk\n");
        var loaded = ConfigDocument.load(file);
        var writes = new AtomicInteger();
        var comments = new ConfigEntityComments(entity, (owner, path, owned, expected, edit, prepareFailureHandler) -> {
            assertThat(owner).isSameAs(entity.configOwner);
            assertThat(path).isEqualTo(file);
            assertThat(expected).isEqualTo(loaded.fingerprint());
            writes.incrementAndGet();
            return null;
        }, (owner, operation) -> { throw new AssertionError("Unexpected thread check"); }, Logger.getAnonymousLogger());

        assertThat(comments.rewriteTokenComments(loaded, true)).isNull();
        assertThat(writes.get()).isEqualTo(1);

        assertThat(comments.rewriteTokenComments(loaded, false).applied()).isTrue();
        assertThat(writes.get()).isEqualTo(1);
    }

    static final class StartupEntity extends AbstractConfigEntity {
        @ConfigEntry private String configured = "initial";
        @ConfigEntry private String defaulted = "default";

        StartupEntity() {
            super("config.yml");
        }
    }
}
