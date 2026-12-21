package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.ConfigFileStubs;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.config.ConfigWriteRefusedException;
import com.ultikits.ultitools.config.EntryPresence;
import com.ultikits.ultitools.config.convert.ConfigConverter;
import com.ultikits.ultitools.config.convert.ConversionContext;
import com.ultikits.ultitools.config.convert.ConverterRegistry;
import com.ultikits.ultitools.config.document.ConfigDocument;
import com.ultikits.ultitools.exceptions.ConfigurationException;

class ConfigWriteScalingTest {
    @TempDir Path root;
    private final UltiToolsPlugin plugin = mock(ConfigScanTestModule.class);
    private final ConfigManager manager = new ConfigManager();

    @BeforeEach
    void setup() {
        when(plugin.getPluginName()).thenReturn("ConfigProbe");
        when(plugin.getResourceFolderPath()).thenReturn(root.toString());
        ConfigFileStubs.stubConfigFolder(plugin, root.toFile());
    }

    private record Counted(int number) { }

    public static class Values extends AbstractConfigEntity {
        @ConfigEntry Map<String, Counted> entries = new LinkedHashMap<>();
        public Values(String path) { super(path); }
    }

    @Test
    void saveConvertsEachMapValueOnceForAllChanges() throws Exception {
        var text = new StringBuilder("entries:\n");
        for (int i = 0; i < 40; i++) { text.append("  k").append(i).append(": 1\n"); }
        Path file = Files.writeString(root.resolve("values.yml"), text);
        var registry = new ConverterRegistry(ConverterRegistry.framework());
        var reads = new AtomicInteger();
        registry.register(Counted.class, new ConfigConverter<Counted>() {
            @Override public Object toPlain(Counted value, ConversionContext ctx) { return value.number(); }
            @Override public Counted fromPlain(Object value, ConversionContext ctx) {
                reads.incrementAndGet();
                return new Counted((int) value);
            }
        }, true);
        try (var registrations = mockStatic(ConverterRegistry.class, CALLS_REAL_METHODS)) {
            registrations.when(() -> ConverterRegistry.forModule(plugin)).thenReturn(registry);
            var config = new Values("values.yml");
            config.init(plugin);
            assertThat(reads.get()).isEqualTo(40);
            reads.set(0);
            config.entries.replaceAll((key, value) -> new Counted(2));
            config.save();
            assertThat(Files.readString(file)).isEqualTo(text.toString().replace(": 1", ": 2"));
            assertThat(reads.get()).isEqualTo(40);
            assertThat(config.isModifiedSinceSnapshot()).isFalse();
        }
    }

    public static class Numbers extends AbstractConfigEntity {
        @ConfigEntry Map<String, Integer> entries = new LinkedHashMap<>();
        public Numbers(String path) { super(path); }
    }

    @Test
    void mixedEditsAdvanceOnlyTheAcknowledgedEntries() throws Exception {
        String before = "entries:\n  quoted: '1'\n  bad: nope\n  other: 3\n  first: 4\n  second: 5\n";
        Path file = Files.writeString(root.resolve("values.yml"), before);
        var config = new Numbers("values.yml");
        config.init(plugin);
        assertThat(config.entries).containsEntry("quoted", 1).doesNotContainKey("bad");
        Files.writeString(file, before.replace("other: 3", "other: 30"));
        config.entries.put("quoted", 11);
        config.entries.put("bad", 12);
        config.entries.put("other", 13);
        config.entries.put("added", 14);
        config.entries.remove("first");
        config.entries.remove("second");
        config.save();
        assertThat(Files.readString(file)).isEqualTo("entries:\n  quoted: 11\n  bad: nope\n  other: 30\n  added: 14\n");
        assertThat(config.isModifiedSinceSnapshot()).isTrue();
        config.entries.put("quoted", 21);
        config.entries.put("added", 24);
        config.save();
        assertThat(Files.readString(file)).isEqualTo("entries:\n  quoted: 21\n  bad: nope\n  other: 30\n  added: 24\n");
    }

    @Test
    void yamlPositionsFollowInsertionsRemovalsAndWholeMapReplacement() throws Exception {
        var document = ConfigDocument.parse("rules:\n  a: 1\n  b: 2\n  c: 3\n");
        document.set(List.of("rules", "d"), 4);
        document.set(List.of("rules", "d"), 5);
        document.remove(List.of("rules", "a"));
        document.set(List.of("rules", "c"), 6);
        assertThat(document.render()).isEqualTo("rules:\n  b: 2\n  c: 6\n  d: 5\n");
        document.set(List.of("rules"), Map.of("d", 7, "extra", 8));
        document.set(List.of("rules", "d"), 9);
        assertThat(document.render()).isEqualTo("rules:\n  d: 9\n  extra: 8\n");
    }

    public static class Rules extends AbstractConfigEntity {
        @ConfigEntry Map<String, Map<String, Map<String, Integer>>> rules = new LinkedHashMap<>();
        public Rules(String path) { super(path); }
    }

    @Test
    void nestedInsertCreatesOnlyTheNamedBranchAndChecksPresence() throws Exception {
        Path file = Files.writeString(root.resolve("rules.yml"), "rules: {}\n# operator\nother: keep\n");
        Rules config = new Rules("rules.yml");
        config.init(plugin);
        config.rules.put("a", Map.of("b", Map.of("k1", 1, "k2", 2), "c", Map.of("k3", 3)));
        assertThatThrownBy(() -> config.saveOperatorMapEntry(EntryPresence.MUST_BE_PRESENT, "rules", "a", "b", "k1"))
                .isInstanceOf(ConfigWriteRefusedException.class);
        config.saveOperatorMapEntry(EntryPresence.MUST_BE_ABSENT, "rules", "a", "b", "k1");
        assertThat(Files.readString(file)).isEqualTo("rules:\n  a:\n    b:\n      k1: 1\n# operator\nother: keep\n");
        assertThat(config.isModifiedSinceSnapshot()).isTrue();
        config.saveOperatorMapEntry("rules", "a", "b", "k2");
        assertThat(Files.readString(file)).contains("k1: 1\n      k2: 2").doesNotContain("k3");
    }

    @Test
    void nestedWriteReplacesAnExplicitNullAtTheNamedKey() throws Exception {
        Path file = Files.writeString(root.resolve("rules.yml"), "rules: {}\n");
        Rules config = new Rules("rules.yml");
        config.init(plugin);
        config.rules.put("a", Map.of("b", Map.of("k1", 1)));
        Files.writeString(file, "rules:\n  a:\n    b:\n      k1: null\n");
        config.saveOperatorMapEntry("rules", "a", "b", "k1");
        assertThat(Files.readString(file)).isEqualTo("rules:\n  a:\n    b:\n      k1: 1\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {"rules: null", "rules: ~", "rules:\n  a: null", "rules: {other: keep}", "rules: {a: {}}"})
    void nestedInsertCannotOwnOtherKeysOrANullParent(String line) throws Exception {
        Path file = Files.writeString(root.resolve("rules.yml"), "rules: {}\n");
        Rules config = new Rules("rules.yml");
        config.init(plugin);
        config.rules.put("a", Map.of("b", Map.of("k1", 1)));
        Files.writeString(file, line + "\n");
        assertThatThrownBy(() -> config.saveOperatorMapEntry("rules", "a", "b", "k1"))
                .isInstanceOf(ConfigWriteRefusedException.class);
        assertThat(Files.readString(file)).isEqualTo(line + "\n");
    }

    @ConfigEntity("warps")
    public static class Warp extends AbstractConfigEntity {
        @ConfigEntry String world;
        public Warp(String path) { super(path); }
    }

    @Test
    void startupAndReloadScanOncePerDirectoryAndParseOncePerFile() throws Exception {
        Path dir = Files.createDirectory(root.resolve("warps"));
        for (int i = 0; i < 8; i++) { Files.writeString(dir.resolve(i + ".yml"), "world: earth\n"); }
        var stale = Files.createFile(dir.resolve("0.yml.tmp-1234567890abcdef"));
        var unrelated = Files.createFile(dir.resolve("other.tmp-1234567890abcdef"));
        var scans = new AtomicInteger();
        var parses = new AtomicInteger();
        try (var documents = mockStatic(ConfigDocument.class, call -> {
            if (call.getMethod().getName().equals("parse")) { parses.incrementAndGet(); }
            return call.callRealMethod();
        }); var files = mockStatic(Files.class, call -> {
            if (call.getMethod().getName().equals("newDirectoryStream") && dir.equals(call.getArgument(0))) {
                scans.incrementAndGet();
            }
            return call.callRealMethod();
        })) {
            try (var startup = ConfigManager.beginExternalInitialization(plugin)) {
                manager.registerForOwner(UltiToolsPlugin.configOwner(plugin), new Warp("warps"));
                assertThat(stale).exists();
                ConfigManager.commitHostInitialization(plugin);
            }
            assertThat(stale).doesNotExist();
            assertThat(unrelated).exists();
            int startupScans = scans.getAndSet(0);
            int startupParses = parses.getAndSet(0);
            Files.createFile(stale);
            Files.writeString(dir.resolve("1.yml"), "world: mars\n");
            manager.reloadConfigs(plugin);
            manager.refreshFrameworkComments(plugin);
            assertThat(stale).doesNotExist();
            assertThat(manager.getConfigEntity(plugin, "warps/1.yml", Warp.class).world).isEqualTo("mars");
            assertAll(() -> assertThat(startupScans).isOne(), () -> assertThat(startupParses).isEqualTo(8),
                    () -> assertThat(scans.get()).isOne(), () -> assertThat(parses.get()).isEqualTo(8));
        }
    }

    @ConfigEntity("invalid.yml")
    public static class Hidden extends AbstractConfigEntity {
        private Hidden(String path) { super(path); }
        public Hidden() { super("unused.yml"); }
    }

    @ConfigEntity("invalid.yml")
    public static class Throws extends AbstractConfigEntity {
        public Throws(String path) { super(path); throw new IllegalArgumentException("private value"); }
        public Throws() { super("unused.yml"); }
    }

    @ConfigEntity("invalid.yml")
    public static class Missing extends AbstractConfigEntity {
        public Missing(Path path) { super(path.toString()); }
    }

    @Test
    void discoveryReportsTheConstructorFailureWithoutValuesOrFallback() {
        assertAll(() -> checkFailure(Hidden.class, "not accessible"),
                () -> checkFailure(Throws.class, "threw java.lang.IllegalArgumentException"),
                () -> checkFailure(Missing.class, "no (String) or no-arg constructor"));
    }

    private void checkFailure(Class<?> type, String reason) {
        var loader = getClass().getClassLoader();
        try (var registries = mockStatic(ConverterRegistry.class, CALLS_REAL_METHODS)) {
            registries.when(() -> ConverterRegistry.prepareSelectedConfigs(plugin, new String[]{"probe"}, loader))
                    .thenReturn(java.util.Set.of(type));
            assertThatThrownBy(() -> manager.registerAll(plugin, "probe", loader))
                    .isInstanceOf(ConfigurationException.class).hasMessageContaining(type.getName())
                    .hasMessageContaining(reason).hasMessageNotContaining("private value");
        }
    }
}
