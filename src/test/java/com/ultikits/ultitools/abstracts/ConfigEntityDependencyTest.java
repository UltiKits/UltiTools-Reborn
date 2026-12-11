package com.ultikits.ultitools.abstracts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ultikits.ultitools.config.ConfigOwnerStubs;
import com.ultikits.ultitools.config.convert.ConverterRegistry;
import java.nio.file.Path;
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
}
