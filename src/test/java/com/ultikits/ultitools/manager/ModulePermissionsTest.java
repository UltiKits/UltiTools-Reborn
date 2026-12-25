package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;

import com.ultikits.testfixtures.modulepermissions.PermissionModule;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.TestHelper;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockito.Mockito;

/** #1884: the {@code permissions:} section of a packaged module's {@code plugin.yml} takes effect. */
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class ModulePermissionsTest {
    private static final String NODES = """
            permissions:
              fixture.use:
                description: Everyone may use it.
                default: true
                children:
                  fixture.use.child: true
              fixture.unspecified:
                description: No default.
              fixture.nobody:
                default: false
            """;

    @TempDir
    File tempDir;

    private final List<URLClassLoader> loaders = new ArrayList<>();
    private final List<LogRecord> warnings = new ArrayList<>();
    private Handler capture;
    private ServerMock server;
    private PluginManager manager;

    /** Defines the module's own class from its JAR, as each installed copy does. */
    private static final class ModuleLoader extends URLClassLoader {
        ModuleLoader(URL jar, ClassLoader parent) {
            super(new URL[]{jar}, parent);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                if (!PermissionModule.class.getName().equals(name)) {
                    return super.loadClass(name, resolve);
                }
                Class<?> loaded = findLoadedClass(name);
                return loaded != null ? loaded : findClass(name);
            }
        }
    }

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        MockBukkit.createMockPlugin();
        TestHelper.mockUltiToolsInstance(framework -> {
            ModuleRegistrationFixture.framework(framework, new File(tempDir, "UltiTools"));
            Mockito.when(framework.getConfig()).thenReturn(new YamlConfiguration());
            Mockito.when(framework.getConfigManager()).thenReturn(Mockito.mock(ConfigManager.class));
        });
        manager = new PluginManager();
        capture = new Handler() {
            @Override
            public void publish(LogRecord logRecord) {
                if (logRecord.getLevel().intValue() >= Level.WARNING.intValue()) {
                    warnings.add(logRecord);
                }
            }

            @Override
            public void flush() {
                // Nothing buffered.
            }

            @Override
            public void close() {
                // Nothing to release.
            }
        };
        Bukkit.getLogger().addHandler(capture);
    }

    @AfterEach
    void tearDown() throws IOException {
        Bukkit.getLogger().removeHandler(capture);
        for (URLClassLoader loader : loaders) {
            loader.close();
        }
        MockBukkitHelper.safeUnmock();
    }

    private UltiToolsPlugin module(String version, String permissions) throws Exception {
        return module(PermissionModule.class.getName(), version, permissions);
    }

    private UltiToolsPlugin module(String main, String version, String permissions) throws Exception {
        File jar = new File(tempDir, "fixture-" + version + ".jar");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar.toPath()))) {
            out.putNextEntry(new JarEntry("plugin.yml"));
            out.write(("name: Fixture\nversion: '" + version + "'\nmain: " + main + "\napi-version: 700\n" + permissions)
                    .getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            String entry = PermissionModule.class.getName().replace('.', '/') + ".class";
            out.putNextEntry(new JarEntry(entry));
            try (InputStream bytes = PermissionModule.class.getClassLoader().getResourceAsStream(entry)) {
                bytes.transferTo(out);
            }
            out.closeEntry();
        }
        var loader = new ModuleLoader(jar.toURI().toURL(), getClass().getClassLoader());
        loaders.add(loader);
        return (UltiToolsPlugin) loader.loadClass(PermissionModule.class.getName()).getDeclaredConstructor().newInstance();
    }

    private boolean register(UltiToolsPlugin module) {
        return ModuleRegistrationFixture.register(manager, module);
    }

    private static Permission node(String name) {
        return Bukkit.getPluginManager().getPermission(name);
    }

    private static List<String> defaultGrants(boolean operator) {
        return Bukkit.getPluginManager().getDefaultPermissions(operator).stream().map(Permission::getName).toList();
    }

    private PlayerMock player(boolean operator) {
        PlayerMock player = server.addPlayer();
        player.setOp(operator);
        return player;
    }

    @Test
    void declaredNodesAndDefaultsApplyOnceTheModuleIsLoaded() throws Exception {
        PlayerMock player = player(false);
        PlayerMock operator = player(true);
        UltiToolsPlugin module = module("1.0.0", NODES);

        assertThat(register(module)).isTrue();

        assertThat(node("fixture.use").getDescription()).isEqualTo("Everyone may use it.");
        assertThat(player.hasPermission("fixture.use")).isTrue();
        assertThat(player.hasPermission("fixture.use.child")).isTrue();
        assertThat(node("fixture.unspecified").getDefault()).isEqualTo(PermissionDefault.OP);
        assertThat(player.hasPermission("fixture.unspecified")).isFalse();
        assertThat(operator.hasPermission("fixture.unspecified")).isTrue();
        assertThat(operator.hasPermission("fixture.nobody")).isFalse();
        assertThat(warnings).isEmpty();
    }

    @Test
    void unloadingWithdrawsNodesAndEverythingTheyGranted() throws Exception {
        PlayerMock player = player(false);
        PlayerMock assigned = player(false);
        assigned.addAttachment(MockBukkit.createMockPlugin("Permissions"), "fixture.nobody", true);
        UltiToolsPlugin module = module("1.0.0", NODES + "    children: {fixture.nobody.child: true}\n");
        assertThat(register(module)).isTrue();
        assertThat(assigned.hasPermission("fixture.nobody.child")).isTrue();

        manager.unregister(module);

        assertThat(node("fixture.use")).isNull();
        assertThat(node("fixture.unspecified")).isNull();
        assertThat(node("fixture.nobody")).isNull();
        assertThat(defaultGrants(false)).noneMatch(name -> name.startsWith("fixture."));
        assertThat(defaultGrants(true)).noneMatch(name -> name.startsWith("fixture."));
        assertThat(player.hasPermission("fixture.use")).isFalse();
        assertThat(player.hasPermission("fixture.use.child")).isFalse();
        assertThat(assigned.hasPermission("fixture.nobody")).as("an operator's own assignment stays").isTrue();
        assertThat(assigned.hasPermission("fixture.nobody.child")).isFalse();
    }

    @Test
    void anotherOwnersNodeIsKeptThroughLoadAndUnload() throws Exception {
        Permission foreign = new Permission("Fixture.Use", PermissionDefault.FALSE);
        Bukkit.getPluginManager().addPermission(foreign);
        PlayerMock player = player(false);
        UltiToolsPlugin module = module("1.0.0", NODES);

        assertThat(register(module)).isTrue();

        assertThat(node("fixture.use")).isSameAs(foreign);
        assertThat(player.hasPermission("fixture.use")).isFalse();
        assertThat(node("fixture.unspecified")).isNotNull();
        assertThat(warnings).singleElement().satisfies(record -> assertThat(record.getMessage())
                .startsWith("[ULTI-6000] What happened: Module 'Fixture' declares permission nodes that are already "
                        + "registered: fixture.use. The existing definitions stay in effect.\n")
                .contains("How to fix: Definitions in the server's permissions.yml are intended overrides and need "
                        + "no action. "));

        manager.unregister(module);

        assertThat(node("fixture.use")).isSameAs(foreign);
        assertThat(foreign.getDefault()).isEqualTo(PermissionDefault.FALSE);
        assertThat(node("fixture.unspecified")).isNull();
    }

    @Test
    void aNodeSomeoneElseRegisteredAfterRemovingOursIsNotRemovedOnUnload() throws Exception {
        UltiToolsPlugin module = module("1.0.0", NODES);
        assertThat(register(module)).isTrue();
        Permission foreign = new Permission("fixture.use", PermissionDefault.TRUE);
        Bukkit.getPluginManager().removePermission("fixture.use");
        Bukkit.getPluginManager().addPermission(foreign);

        manager.unregister(module);

        assertThat(node("fixture.use")).isSameAs(foreign);
        assertThat(foreign.getDefault()).isEqualTo(PermissionDefault.TRUE);
        assertThat(Bukkit.getPluginManager().getDefaultPermissions(false))
                .filteredOn(node -> node.getName().startsWith("fixture.")).containsExactly(foreign);
        assertThat(node("fixture.nobody")).isNull();
    }

    @Test
    void aNodeRemovedInCodeStillLosesItsDefaultGrantOnUnload() throws Exception {
        PlayerMock player = player(false);
        UltiToolsPlugin module = module("1.0.0", NODES);
        assertThat(register(module)).isTrue();
        Bukkit.getPluginManager().removePermission("fixture.use");

        manager.unregister(module);

        assertThat(node("fixture.use")).isNull();
        assertThat(defaultGrants(false)).noneMatch(name -> name.startsWith("fixture."));
        assertThat(player.hasPermission("fixture.use")).isFalse();
    }

    @Test
    void aReplacementsDeclarationsReplaceThoseOfTheCopyItSupersedes() throws Exception {
        PlayerMock player = player(false);
        assertThat(register(module("1.0.0", NODES))).isTrue();

        assertThat(register(module("2.0.0", """
                permissions:
                  fixture.use: {default: op}
                  fixture.added: {default: true}
                """))).isTrue();

        assertThat(node("fixture.use").getDefault()).isEqualTo(PermissionDefault.OP);
        assertThat(player.hasPermission("fixture.use")).isFalse();
        assertThat(player.hasPermission("fixture.added")).isTrue();
        assertThat(node("fixture.unspecified")).isNull();
        assertThat(warnings).isEmpty();
    }

    @Test
    void aFailedReplacementLeavesTheRunningCopysNodesInPlace() throws Exception {
        PlayerMock player = player(false);
        UltiToolsPlugin running = module("1.0.0", NODES);
        assertThat(register(running)).isTrue();

        assertThat(register(module("9.0.0", """
                permissions:
                  fixture.use: {default: false}
                  fixture.added: {default: true}
                """))).isFalse();

        assertThat(manager.getPluginList()).containsExactly(running);
        assertThat(node("fixture.use").getDefault()).isEqualTo(PermissionDefault.TRUE);
        assertThat(player.hasPermission("fixture.use")).isTrue();
        assertThat(player.hasPermission("fixture.use.child")).isTrue();
        assertThat(node("fixture.nobody").getDefault()).isEqualTo(PermissionDefault.FALSE);
        assertThat(node("fixture.added")).isNull();
        assertThat(player.hasPermission("fixture.added")).isFalse();

        manager.unregister(running);
        assertThat(node("fixture.use")).isNull();
        assertThat(player.hasPermission("fixture.use")).isFalse();
    }

    @Test
    void aNodeTheModuleRegistersInCodeKeepsThatDefinition() throws Exception {
        assertThat(register(module("3.0.0", NODES))).isTrue();

        assertThat(node("fixture.use").getDefault()).isEqualTo(PermissionDefault.FALSE);
        assertThat(node("fixture.unspecified")).isNotNull();
        assertThat(warnings).singleElement()
                .satisfies(record -> assertThat(record.getMessage()).contains("already registered: fixture.use."));
    }

    @Test
    void aFailureAfterActivationWithdrawsTheNodes() throws Exception {
        PlayerMock player = player(false);
        UltiToolsPlugin module = module("1.0.0", NODES);
        ListenerManager listeners = UltiTools.getInstance().getListenerManager();
        Mockito.doAnswer(call -> {
            assertThat(player.hasPermission("fixture.use")).isTrue();
            throw new IllegalStateException("listener registration failed");
        }).when(listeners).registerAll(module);

        assertThat(register(module)).isFalse();

        assertThat(node("fixture.use")).isNull();
        assertThat(player.hasPermission("fixture.use")).isFalse();
    }

    @Test
    void aModuleThatDeclinesToStartLeavesNoNodes() throws Exception {
        assertThat(register(module("9.0.0", NODES))).isFalse();

        assertThat(node("fixture.use")).isNull();
        assertThat(defaultGrants(false)).noneMatch(name -> name.startsWith("fixture."));
    }

    @Test
    void aDescriptorOwnedByAServerPluginIsLeftToTheServer() throws Exception {
        // A connector shipped inside an external plugin's JAR: the server registers that plugin's nodes.
        String serverPlugin = "org.bukkit.plugin.java.JavaPlugin";
        assertThat(register(module(serverPlugin, "1.0.0", NODES))).isTrue();

        assertThat(node("fixture.use")).isNull();
        assertThat(warnings).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"permissions: [fixture.use]\n", "permissions: fixture.use\n"})
    void aSectionOfTheWrongTypeIsReportedAndTheModuleStillLoads(String permissions) throws Exception {
        assertThat(register(module("1.0.0", permissions))).isTrue();

        assertThat(node("fixture.use")).isNull();
        assertThat(warnings).singleElement().satisfies(record -> assertThat(record.getMessage())
                .startsWith("[ULTI-6000] What happened: Module 'Fixture' declares 'permissions'")
                .contains("None of its nodes were registered.\nHow to fix: Write each node as a key"));
    }

    @Test
    void anInvalidNodeIsReportedAndTheOthersAreRegistered() throws Exception {
        assertThat(register(module("1.0.0", """
                permissions:
                  fixture.use: {default: sometimes}
                  fixture.added: {default: true}
                """))).isTrue();

        assertThat(node("fixture.use")).isNull();
        assertThat(node("fixture.added")).isNotNull();
        assertThat(warnings).singleElement().satisfies(record -> assertThat(record.getMessage())
                .isEqualTo("[UltiTools-API] Permission node 'fixture.use' in plugin.yml of module 'Fixture' is invalid"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "permissions:\n", "permissions: {}\n"})
    void aModuleWithoutNodesRegistersNothing(String permissions) throws Exception {
        var before = Bukkit.getPluginManager().getPermissions();

        assertThat(register(module("1.0.0", permissions))).isTrue();

        assertThat(Bukkit.getPluginManager().getPermissions()).isEqualTo(before);
        assertThat(warnings).isEmpty();
    }
}
