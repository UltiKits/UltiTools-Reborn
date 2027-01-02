package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import com.ultikits.testfixtures.pluginsfolder.Shop;
import com.ultikits.testfixtures.pluginsfolder.Shop.AdvertModule;
import com.ultikits.testfixtures.pluginsfolder.Shop.AuctionByClassModule;
import com.ultikits.testfixtures.pluginsfolder.Shop.AuctionModule;
import com.ultikits.testfixtures.pluginsfolder.Shop.BankModule;
import com.ultikits.testfixtures.pluginsfolder.Shop.NotingModule;
import com.ultikits.testfixtures.pluginsfolder.Shop.ShopModule;
import com.ultikits.testfixtures.pluginsfolder.Shop.ShopPlugin;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.api.ModulePlugin;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.utils.PluginYmlReader;
import io.papermc.paper.plugin.configuration.PluginMeta;
import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

/** A module whose JAR the server loaded from {@code plugins/}, next to modules from the modules folder. */
class PluginsFolderModulesTest extends LiveReplacementTestBase {
    private static final String AS_TOLD = "Do what the line above says, then restart the server.";

    private final List<String> log = new ArrayList<>();
    private final List<Plugin> disabled = new ArrayList<>();
    private final Handler recorder = new Handler() {
        @Override public void publish(LogRecord entry) { log.add(entry.getMessage()); }
        @Override public void flush() { /* Nothing is buffered. */ }
        @Override public void close() { /* Nothing is open. */ }
    };
    private Logger serverLog;
    /** Whether the server already disabled the plugin while its module was starting. */
    private boolean endedItself;
    private CommandMessageTestSupport catalogue;
    private AutoCloseable messages;

    /** Finds its own classes first and then those of the plugins it joined, as the server's plugin class loader does. */
    private static final class JarLoader extends URLClassLoader {
        private final List<ClassLoader> joined;
        private boolean closed;

        JarLoader(Path jar, ClassLoader... joined) throws IOException {
            super(new URL[]{jar.toUri().toURL()}, PluginsFolderModulesTest.class.getClassLoader());
            this.joined = List.of(joined);
        }

        @Override
        public void close() throws IOException {
            closed = true;
            super.close();
        }

        /** As with the server's loader, only files of its own JAR, although it loads classes of the server. */
        @Override
        public URL getResource(String name) {
            return findResource(name);
        }

        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            if (closed) {
                throw new IllegalStateException("zip file closed"); // As the server's loader answers.
            }
            return super.findClass(name);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.startsWith(Shop.class.getPackageName())) {
                try {
                    return super.loadClass(name, resolve);
                } catch (ClassNotFoundException notHere) {
                    return loadJoined(name, notHere);
                }
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded != null) {
                    return loaded;
                }
                try {
                    return findClass(name);
                } catch (ClassNotFoundException notHere) {
                    return loadJoined(name, notHere);
                }
            }
        }

        private Class<?> loadJoined(String name, ClassNotFoundException notHere) throws ClassNotFoundException {
            for (ClassLoader other : joined) {
                try {
                    return other.loadClass(name);
                } catch (ClassNotFoundException notThere) {
                    notHere.addSuppressed(notThere);
                }
            }
            throw notHere;
        }
    }

    @BeforeEach
    void watch() throws Exception {
        catalogue = new CommandMessageTestSupport("en");
        messages = FrameworkMessages.overrideForTests(catalogue.messages(), Locale.ENGLISH);
        Shop.events().clear();
        doReturn(true).when(framework).isEnabled();
        serverLog = Bukkit.getLogger();
        serverLog.addHandler(recorder);
    }

    @AfterEach
    void forget() throws Exception {
        messages.close();
        catalogue.close();
        serverLog.removeHandler(recorder);
        System.getProperties().remove(Shop.EVENTS);
    }

    @Test
    void theModuleStartsAndEndsWithItsPlugin() throws Exception {
        Path jar = jar("plugins/Shop.jar", "Shop", "1.0", ShopModule.class, "");
        ModulePlugin plugin = plugin(jar);

        plugin.onEnable();

        assertThat(disabled).isEmpty();
        assertThat(Shop.events()).containsExactly("start Shop 1.0");
        UltiToolsPlugin module = only();
        assertThat(module.getClass().getClassLoader()).isSameAs(plugin.getClass().getClassLoader());
        assertThat(plugins.pluginsFolderJar(module)).isEqualTo(jar.toFile());
        assertThat(plugins.getStartProblems()).isEmpty();
        // /upm uninstall deletes the files this index names.
        assertThat(plugins.getModuleJarIndex().jarsDeclaring(ShopModule.class.getName())).isEmpty();

        plugin.onDisable();

        assertThat(Shop.events()).containsExactly("start Shop 1.0", "end Shop 1.0");
        assertThat(plugins.getPluginList()).isEmpty();
        assertThat(plugins.pluginsFolderJar(module)).isNull();
    }

    /** The server closes the class loader of a plugin that it disables, and keeps using it when the plugin is enabled again. */
    @Test
    void aPluginThatIsEnabledAgainStartsItsModuleAgain() throws Exception {
        ModulePlugin plugin = plugin(jar("plugins/Shop.jar", "Shop", "1.0", ShopModule.class, ""));
        plugin.onEnable();
        plugin.onDisable();
        ((JarLoader) plugin.getClass().getClassLoader()).close();

        plugin.onEnable();

        assertThat(disabled).isEmpty();
        assertThat(Shop.events()).containsExactly("start Shop 1.0", "end Shop 1.0", "start Shop 1.0");
        assertThat(only().getPluginName()).isEqualTo("Shop");
        assertThat(plugins.getStartProblems()).isEmpty();
        assertThat(log).noneMatch(line -> line.contains("zip file closed") || line.contains("skipped"));
    }

    @Test
    void whatTheServerDoesNotHaveIsNamedHereToo() throws Exception {
        plugins.referenceCheck = new ReferenceCheck(plugins, Runnable::run);
        when(framework.getDescription()).thenReturn(new PluginDescriptionFile("UltiTools", "7.19.0", "unused.Main"));
        plugin(jar("plugins/Bank.jar", "Bank", "1.0", BankModule.class, "")).onEnable();
        assertThat(log).noneMatch(line -> line.contains("does not have"));
        Path jar = jar("plugins/Shop.jar", "Shop", "1.0", ShopModule.class, "");
        String name = Shop.class.getPackageName();
        var later = NewerServer.compile(folder, "package " + name + "; class Later { void use(org.bukkit.Note note) { note.isLater(); } }");
        try (var files = FileSystems.newFileSystem(jar)) {
            Files.write(files.getPath(name.replace('.', '/'), "Later.class"), later.values().iterator().next());
        }

        plugin(jar).onEnable();

        assertThat(plugins.getPluginList()).hasSize(2);
        assertThat(log).filteredOn(line -> line.contains("does not have")).singleElement().asString()
                .startsWith("[UltiTools-API] Module 'Shop' 1.0 uses 1 class, method or field").contains("(Note.isLater)");
    }

    /** Its package name looks like the server's, but another plugin brings the class. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aClassOfAPluginInThePaperDescriptorIsThere(boolean declared) throws Exception {
        plugins.referenceCheck = new ReferenceCheck(plugins, Runnable::run);
        when(framework.getDescription()).thenReturn(new PluginDescriptionFile("UltiTools", "7.19.0", "unused.Main"));
        Path jar = jar("plugins/Shop.jar", "Shop", "1.0", ShopModule.class, "");
        String tag = "net/kyori/adventure/nbt/Tag.class";
        String user = Shop.class.getPackageName() + ".User";
        var classes = NewerServer.compile(folder, "package net.kyori.adventure.nbt; public class Tag { public static int size() { return 5; } }",
                "package " + Shop.class.getPackageName() + "; public class User { public static int use() { return net.kyori.adventure.nbt.Tag.size(); } }");
        try (var files = FileSystems.newFileSystem(jar)) {
            Files.write(files.getPath(user.replace('.', '/') + ".class"), classes.get(user.replace('.', '/') + ".class"));
        }
        ClassLoader packets = ServerPlugins.add(folder, "Packets", Map.of(tag, classes.get(tag)));
        ModulePlugin plugin = declared ? plugin(jar, packets) : plugin(jar);
        when(plugin.getPluginMeta().getPluginSoftDependencies()).thenReturn(declared ? List.of("Packets") : List.of());

        plugin.onEnable();

        var use = only().getClass().getClassLoader().loadClass(user).getMethod("use");
        if (declared) {
            assertThat(use.invoke(null)).isEqualTo(5);
            assertThat(log).noneMatch(line -> line.contains("does not have"));
        } else {
            assertThatThrownBy(() -> use.invoke(null)).hasCauseInstanceOf(NoClassDefFoundError.class);
            assertThat(log).filteredOn(line -> line.contains("does not have")).singleElement().asString()
                    .contains("(net.kyori.adventure.nbt.Tag)");
        }
    }

    @Test
    void bothPlacesGiveTheModuleTheSameFolders() throws Exception {
        UltiToolsPlugin fromFolder = inModulesFolder("Shop", "1.0", ShopModule.class);
        String config = configFolder(fromFolder);
        plugins.unregister(fromFolder);

        plugin(jar("plugins/Shop.jar", "Shop", "1.0", ShopModule.class, "")).onEnable();

        assertThat(only()).isNotSameAs(fromFolder);
        assertThat(configFolder(only())).isEqualTo(config);
        assertThat(only().getPluginName()).isEqualTo("Shop");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.9", "1.0", "2.0"})
    void theCopyInTheModulesFolderKeepsRunningWhateverTheVersions(String version) throws Exception {
        UltiToolsPlugin running = inModulesFolder("Shop", "1.0", ShopModule.class);
        Path second = jar("plugins/Shop-" + version + ".jar", "Shop", version, ShopModule.class, "");
        ModulePlugin plugin = plugin(second);

        plugin.onEnable();

        assertThat(disabled).containsExactly(plugin);
        assertThat(only()).isSameAs(running);
        assertThat(Shop.events()).containsExactly("start Shop 1.0");
        assertThat(plugins.pluginsFolderJar(running)).isNull();
        assertThat(log).filteredOn(line -> line.contains("installed twice")).singleElement().asString()
                .contains("Version 1.0", folder.resolve("modules/Shop.jar").toString(), "version " + version, second.toString());
        assertThat(plugins.getStartProblems()).singleElement().satisfies(problem -> {
            assertThat(problem.getKind()).isEqualTo(StartProblem.Kind.DUPLICATE);
            assertThat(problem.getFile()).isEqualTo(second.toFile().getName());
        });

        plugin.onDisable();

        assertThat(only()).isSameAs(running);
    }

    @ParameterizedTest
    @CsvSource({"Shop, ''", "SHOP, ''", "Store, ' Shop-ID '"})
    void aCopyWithAnotherMainClassIsStillTheSameModule(String name, String identifier) throws Exception {
        UltiToolsPlugin running = inModulesFolder("Shop", "1.0", ShopModule.class, "identify-string: shop-id\n");
        ModulePlugin plugin = plugin(jar("plugins/New.jar", name, "2.0", AdvertModule.class, "identify-string: '" + identifier + "'\n"));

        plugin.onEnable();

        assertThat(disabled).containsExactly(plugin);
        assertThat(only()).isSameAs(running);
        assertThat(Shop.events()).containsExactly("start Shop 1.0");
        assertThat(log).filteredOn(line -> line.contains("installed twice")).singleElement().asString()
                .contains(folder.resolve("modules/Shop.jar").toString(), folder.resolve("plugins/New.jar").toString());
        assertThat(plugins.getStartProblems()).singleElement()
                .satisfies(problem -> assertThat(problem.getKind()).isEqualTo(StartProblem.Kind.DUPLICATE));
    }

    @Test
    void twoDifferentModulesBothRun() throws Exception {
        inModulesFolder("Shop", "1.0", ShopModule.class, "identify-string: shop-id\n");

        plugin(jar("plugins/Bank.jar", "Bank", "1.0", BankModule.class, "identify-string: bank-id\n")).onEnable();

        assertThat(disabled).isEmpty();
        assertThat(Shop.events()).containsExactly("start Shop 1.0", "start Bank 1.0");
        assertThat(log).noneMatch(line -> line.contains("'Bank'"));
    }

    @Test
    void aModuleThatDisablesItsPluginWhileItStartsIsEnded() throws Exception {
        ModulePlugin plugin = plugin(jar("plugins/Shop.jar", "Shop", "1.0", ShopModule.class, ""));
        onEvent("start", () -> {
            endedItself = true;
            plugin.onDisable();
        });

        plugin.onEnable();

        assertThat(Shop.events()).containsExactly("start Shop 1.0", "end Shop 1.0");
        assertThat(plugins.getPluginList()).isEmpty();
    }

    @Test
    void aModuleBelongsToItsFileUntilItHasEnded() throws Exception {
        Path jar = jar("plugins/Shop.jar", "Shop", "1.0", ShopModule.class, "");
        ModulePlugin plugin = plugin(jar);
        plugin.onEnable();
        UltiToolsPlugin module = only();
        List<File> whileEnding = new ArrayList<>();
        onEvent("end", () -> whileEnding.add(plugins.pluginsFolderJar(module)));

        plugin.onDisable();

        assertThat(whileEnding).containsExactly(jar.toFile());
        assertThat(plugins.pluginsFolderJar(module)).isNull();
    }

    @Test
    void differencesBetweenTheTwoDescriptorsAreWarnedAbout() throws Exception {
        ModulePlugin plugin = plugin(jar("plugins/Shop.jar", "Shop", "1.0", ShopModule.class,
                "depend: [UltiTools, Vault]\nsoftdepend: [Maps, Absent]\n"));
        when(plugin.getPluginMeta().getVersion()).thenReturn("0.9");
        when(plugin.getPluginMeta().getPluginSoftDependencies()).thenReturn(List.of("Maps"));
        for (String installed : List.of("UltiTools", "Vault", "Maps")) {
            when(plugin.getServer().getPluginManager().getPlugin(installed)).thenReturn(mock(Plugin.class));
        }

        plugin.onEnable();

        assertThat(log).filteredOn(line -> line.contains("paper-plugin.yml")).satisfiesExactly(
                line -> assertThat(line).contains("'Shop' version 1.0", "'Shop' version 0.9"),
                line -> assertThat(line).contains("'Vault'", "dependencies.server"));
    }

    @Test
    void aNameThatPaperDoesNotAcceptMayDiffer() throws Exception {
        ModulePlugin plugin = plugin(jar("plugins/Shop.jar", "\u5546\u5e97", "1.0", ShopModule.class, ""));
        when(plugin.getPluginMeta().getName()).thenReturn("Shop");

        plugin.onEnable();

        assertThat(log).noneMatch(line -> line.contains("paper-plugin.yml"));
    }

    @Test
    void anOptionalModuleThatStartsLaterIsWarnedAbout() throws Exception {
        ModulePlugin shop = plugin(jar("plugins/Shop.jar", "Shop", "1.0", ShopModule.class, ""));
        ModulePlugin advert = plugin(jar("plugins/Advert.jar", "Advert", "1.0", AdvertModule.class, ""));
        var server = mock(org.bukkit.plugin.PluginManager.class);
        when(server.getPlugins()).thenReturn(new Plugin[]{advert, shop});
        try (var bukkit = Mockito.mockStatic(Bukkit.class, CALLS_REAL_METHODS)) {
            bukkit.when(Bukkit::getPluginManager).thenReturn(server);
            advert.onEnable();
        }

        assertThat(Shop.events()).containsExactly("start Advert 1.0");
        assertThat(log).filteredOn(line -> line.contains("has not started")).singleElement().asString()
                .contains("'Advert'", "'Shop'", "plugins/Shop.jar", "load: BEFORE");
    }

    @Test
    void aModuleThatDoesNotStartLeavesAnEntryAndADisabledPlugin() throws Exception {
        ModulePlugin plugin = plugin(jar("plugins/Shop.jar", "Shop", "broken", ShopModule.class, ""));

        plugin.onEnable();

        assertThat(disabled).containsExactly(plugin);
        assertThat(plugins.getPluginList()).isEmpty();
        assertThat(plugins.getStartProblems()).singleElement().satisfies(problem -> {
            assertThat(problem.getName()).isEqualTo("Shop");
            assertThat(problem.getReason()).contains("registerSelf() returned false");
        });
    }

    @Test
    void theCopyInPluginsStartsWhenTheOneInTheModulesFolderDidNot() throws Exception {
        Path broken = jar("modules/Shop.jar", "Shop", "broken", ShopModule.class, "");
        plugins.classLoader = keep(new JarLoader(broken));
        plugins.getModuleJarIndex().record(ShopModule.class.getName(), broken.toFile());
        assertThat(plugins.register(plugins.classLoader.loadClass(ShopModule.class.getName()).asSubclass(UltiToolsPlugin.class)))
                .isFalse();
        Path good = jar("plugins/Shop-1.0.jar", "Shop", "1.0", ShopModule.class, "");

        plugin(good).onEnable();

        assertThat(disabled).isEmpty();
        assertThat(only().getVersion()).isEqualTo("1.0");
        assertThat(plugins.getStartProblems()).singleElement()
                .satisfies(problem -> assertThat(problem.getFile()).isEqualTo("Shop.jar"));
        assertThat(log).filteredOn(line -> line.contains("is running. Keep only one")).singleElement().asString()
                .contains("did not start from " + broken, "version 1.0 from " + good);
    }

    @Test
    void theFailedCopyIsNamedEvenWithAnotherMainClass() throws Exception {
        Path broken = jar("modules/Old.jar", "Shop", "broken", AdvertModule.class, "");
        Path other = jar("modules/Bank.jar", "Bank", "broken", BankModule.class, "");
        plugins.getModuleJarIndex().record(AdvertModule.class.getName(), broken.toFile());
        plugins.getModuleJarIndex().record(BankModule.class.getName(), other.toFile());

        plugin(jar("plugins/Shop.jar", "Shop", "1.0", ShopModule.class, "")).onEnable();

        assertThat(log).filteredOn(line -> line.contains("is running. Keep only one")).singleElement().asString()
                .contains("did not start from " + broken + ",");
    }

    @Test
    void aModuleInPluginsIsFoundByItsIdentifierAndElseByItsName() throws Exception {
        Path named = jar("plugins/Shop.jar", "Shop", "1.0", ShopModule.class, "");
        Path identified = jar("plugins/Market.jar", "Market", "1.0", ShopModule.class, "identify-string: Market-Id\n");
        var server = mock(org.bukkit.plugin.PluginManager.class);
        Plugin[] installed = {mock(Plugin.class), plugin(named), plugin(identified)};
        when(server.getPlugins()).thenReturn(installed);
        try (var bukkit = Mockito.mockStatic(Bukkit.class, CALLS_REAL_METHODS)) {
            bukkit.when(Bukkit::getPluginManager).thenReturn(server);
            assertThat(plugins.pluginsFolderJar("shop-id", "Shop")).isEqualTo(named.toFile());
            assertThat(plugins.pluginsFolderJar("market-id", "Other")).isEqualTo(identified.toFile());
            // Both would use the folder and the database of this name.
            assertThat(plugins.pluginsFolderJar("other-id", "market")).isEqualTo(identified.toFile());
            assertThat(plugins.pluginsFolderJar("other-id", "Other")).isNull();
        }
    }

    @Test
    void aJarWithoutAModuleIsRefusedWithItsReason() throws Exception {
        ModulePlugin plugin = plugin(jar("plugins/Shop.jar", "Shop", "1.0", ShopPlugin.class, ""));

        plugin.onEnable();

        assertThat(disabled).containsExactly(plugin);
        assertThat(plugins.getStartProblems()).singleElement()
                .satisfies(problem -> assertThat(problem.getReason()).contains("not a concrete UltiToolsPlugin"));
    }

    @Test
    void aBootstrapperOnlyRunsInTheModulesFolder() throws Exception {
        ModulePlugin plugin = plugin(jar("plugins/Shop.jar", "Shop", "1.0", ShopModule.class, "bootstrapper: a.b.Early\n"));

        plugin.onEnable();

        assertThat(disabled).containsExactly(plugin);
        assertThat(Shop.events()).isEmpty();
        assertThat(plugins.getStartProblems()).singleElement()
                .satisfies(problem -> {
                    assertThat(problem.getReason()).contains("has a bootstrapper", "Move ");
                    assertThat(adviceOf(problem)).isEqualTo(AS_TOLD);
                });
    }

    /** The list must not cut off what "the line above says". */
    @Test
    void aLongFileNameLeavesTheWholeInstruction() throws Exception {
        Path jar = jar("plugins/" + "Shop".repeat(60) + ".jar", "Shop", "1.0", ShopModule.class, "bootstrapper: a.b.Early\n");

        plugin(jar).onEnable();

        assertThat(plugins.getStartProblems()).singleElement().satisfies(problem -> assertThat(problem.getReason())
                .hasSizeGreaterThan(400).endsWith("to that folder, then restart the server."));
    }

    @Test
    void aRequiredModuleThatDoesNotRunIsNamed() throws Exception {
        ModulePlugin plugin = plugin(jar("plugins/Auction.jar", "Auction", "1.0", AuctionModule.class, ""));

        plugin.onEnable();

        assertThat(disabled).containsExactly(plugin);
        assertThat(plugins.getStartProblems()).singleElement().satisfies(problem -> {
            assertThat(problem.getKind()).isEqualTo(StartProblem.Kind.DEPENDENCY);
            assertThat(problem.getReason()).contains("'Auction' requires module 'Shop', which is not running", "join-classpath");
            assertThat(problem.getAdvice()).as("it has to be installed first").isNull();
        });
    }

    /** The server enables them in the wrong order, because one does not list the other. */
    @Test
    void aRequiredModuleThatOnlyStartsLaterNeedsNoInstallation() throws Exception {
        ModulePlugin shop = plugin(jar("plugins/Shop.jar", "Shop", "1.0", ShopModule.class, ""));
        ModulePlugin auction = plugin(jar("plugins/Auction.jar", "Auction", "1.0", AuctionModule.class, ""));

        withInstalled(shop, auction::onEnable);

        assertThat(plugins.getStartProblems()).singleElement().satisfies(problem -> {
            assertThat(problem.getReason()).contains("which was not running when 'Auction' started", "load: BEFORE")
                    .doesNotContain("is not running");
            assertThat(adviceOf(problem)).isEqualTo(AS_TOLD);
        });
    }

    @Test
    void aRequiredModuleThatFailedHasToStartFirst() throws Exception {
        ModulePlugin shop = plugin(jar("plugins/Shop.jar", "Shop", "1.0", ShopModule.class, "bootstrapper: a.b.Early\n"));
        ModulePlugin auction = plugin(jar("plugins/Auction.jar", "Auction", "1.0", AuctionModule.class, ""));
        shop.onEnable();

        withInstalled(shop, auction::onEnable);

        assertThat(plugins.getStartProblems()).hasSize(2).last().satisfies(problem -> {
            assertThat(problem.getName()).isEqualTo("Auction");
            assertThat(problem.getReason()).contains("which is not running");
            assertThat(problem.getAdvice()).isNull();
        });
    }

    @Test
    void aRequiredModuleInTheOtherFolderIsOutOfReach() throws Exception {
        inModulesFolder("Shop", "1.0", ShopModule.class);
        ModulePlugin plugin = plugin(jar("plugins/Auction.jar", "Auction", "1.0", AuctionModule.class, ""));

        plugin.onEnable();

        assertThat(disabled).containsExactly(plugin);
        assertThat(Shop.events()).containsExactly("start Shop 1.0");
        assertThat(plugins.getStartProblems()).singleElement().satisfies(problem -> {
            assertThat(problem.getKind()).isEqualTo(StartProblem.Kind.DEPENDENCY);
            assertThat(problem.getReason()).contains("cannot use its classes", "modules/Shop.jar", "the same folder");
            assertThat(adviceOf(problem)).isEqualTo(AS_TOLD);
        });
    }

    @ParameterizedTest
    @ValueSource(classes = {AuctionModule.class, AuctionByClassModule.class})
    void aRequiredModuleWhosePluginWasJoinedIsUsed(Class<?> main) throws Exception {
        ModulePlugin shop = plugin(jar("plugins/Shop.jar", "Shop", "1.0", ShopModule.class, ""));
        shop.onEnable();

        plugin(jar("plugins/Auction.jar", "Auction", "1.0", main, ""), shop.getClass().getClassLoader()).onEnable();

        assertThat(disabled).isEmpty();
        assertThat(Shop.events()).containsExactly("start Shop 1.0", "start Auction 1.0");
    }

    @Test
    void aLaterStartForgetsWhyTheFirstOneWasRefused() throws Exception {
        ModulePlugin shop = plugin(jar("plugins/Shop.jar", "Shop", "1.0", ShopModule.class, ""));
        ModulePlugin auction = plugin(jar("plugins/Auction.jar", "Auction", "1.0", AuctionModule.class, ""),
                shop.getClass().getClassLoader());
        auction.onEnable();
        assertThat(plugins.getStartProblems()).hasSize(1);
        shop.onEnable();

        auction.onEnable();

        assertThat(Shop.events()).containsExactly("start Shop 1.0", "start Auction 1.0");
        assertThat(plugins.getStartProblems()).isEmpty();
    }

    @Test
    void anOptionalModuleOutOfReachIsOnlyWarnedAbout() throws Exception {
        inModulesFolder("Shop", "1.0", ShopModule.class);

        plugin(jar("plugins/Advert.jar", "Advert", "1.0", AdvertModule.class, "")).onEnable();

        assertThat(disabled).isEmpty();
        assertThat(Shop.events()).containsExactly("start Shop 1.0", "start Advert 1.0");
        assertThat(log).filteredOn(line -> line.contains("can work together with module 'Shop'")).hasSize(1);
    }

    @Test
    void anAbsentOptionalModuleIsNotMentioned() throws Exception {
        plugin(jar("plugins/Advert.jar", "Advert", "1.0", AdvertModule.class, "")).onEnable();

        assertThat(disabled).isEmpty();
        assertThat(log).noneMatch(line -> line.contains("'Shop'"));
    }

    @Test
    void aModuleInTheModulesFolderIsToldWhereTheModuleItRequiresIs() throws Exception {
        Path shop = jar("plugins/Shop.jar", "Shop", "1.0", ShopModule.class, "");
        withInstalled(plugin(shop), () -> {
            assertThat(PluginsFolderModules.hintForMissing("Shop"))
                    .contains("'Shop' is installed as " + shop, "Put both files in the same folder");
            assertThat(PluginsFolderModules.hintForMissing("ShopModule")).contains(shop.toString());
            assertThat(PluginsFolderModules.hintForMissing("Economy")).isEmpty();
        });
    }

    /** The server knows this plugin, whether or not it has enabled it. */
    private static void withInstalled(ModulePlugin plugin, Runnable action) {
        var server = mock(org.bukkit.plugin.PluginManager.class);
        when(server.getPlugins()).thenReturn(new Plugin[]{mock(Plugin.class), plugin});
        try (var bukkit = Mockito.mockStatic(Bukkit.class, CALLS_REAL_METHODS)) {
            bukkit.when(Bukkit::getPluginManager).thenReturn(server);
            action.run();
        }
    }

    private static String adviceOf(StartProblem problem) {
        return problem.getAdvice() == null ? null : FrameworkMessages.plain(problem.getAdvice());
    }

    @Test
    void ultiToolsStoppingFirstEndsTheModuleOnce() throws Exception {
        ModulePlugin plugin = plugin(jar("plugins/Shop.jar", "Shop", "1.0", ShopModule.class, ""));
        plugin.onEnable();

        plugins.close();
        plugin.onDisable();

        assertThat(Shop.events()).containsExactly("start Shop 1.0", "end Shop 1.0");
    }

    @Test
    void withoutARunningUltiToolsThePluginIsDisabled() throws Exception {
        doReturn(false).when(framework).isEnabled();
        ModulePlugin plugin = plugin(jar("plugins/Shop.jar", "Shop", "1.0", ShopModule.class, ""));

        plugin.onEnable();
        plugin.onDisable();
        singleton.when(UltiTools::getInstance).thenReturn(null);
        plugin.onEnable();
        plugin.onDisable();

        assertThat(disabled).containsExactly(plugin, plugin);
        assertThat(Shop.events()).isEmpty();
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    private static String configFolder(UltiToolsPlugin module) throws Exception {
        var folder = UltiToolsPlugin.class.getDeclaredMethod("getConfigFolder");
        folder.setAccessible(true);
        return (String) folder.invoke(module);
    }

    private UltiToolsPlugin only() {
        assertThat(plugins.getPluginList()).hasSize(1);
        return plugins.getPluginList().getFirst();
    }

    private UltiToolsPlugin inModulesFolder(String name, String version, Class<?> main) throws Exception {
        return inModulesFolder(name, version, main, "");
    }

    private UltiToolsPlugin inModulesFolder(String name, String version, Class<?> main, String more) throws Exception {
        Path jar = jar("modules/" + name + ".jar", name, version, main, more);
        plugins.classLoader = keep(new JarLoader(jar));
        assertThat(plugins.register(plugins.classLoader.loadClass(main.getName()).asSubclass(UltiToolsPlugin.class))).isTrue();
        return plugins.getPluginList().getLast();
    }

    /** The plugin object the server would have made from this JAR. */
    private ModulePlugin plugin(Path jar, ClassLoader... joined) throws Exception {
        Class<?> main = keep(new JarLoader(jar, joined)).loadClass(ShopPlugin.class.getName());
        ModulePlugin plugin = (ModulePlugin) mock(main, withSettings().defaultAnswer(CALLS_REAL_METHODS));
        assertThat(mockingDetails(plugin).isMock()).isTrue();
        var server = mock(Server.class);
        var manager = mock(org.bukkit.plugin.PluginManager.class);
        doAnswer(call -> disabled.add(call.getArgument(0))).when(manager).disablePlugin(Mockito.any());
        when(server.getPluginManager()).thenReturn(manager);
        doReturn(server).when(plugin).getServer();
        doReturn(serverLog).when(plugin).getLogger();
        doAnswer(call -> !endedItself).when(plugin).isEnabled();
        var descriptor = PluginYmlReader.readFromJarFile(jar.toFile());
        PluginMeta meta = mock(PluginMeta.class);
        when(meta.getName()).thenReturn(descriptor.getName());
        when(meta.getVersion()).thenReturn(descriptor.getVersion());
        when(meta.getPluginDependencies()).thenReturn(List.of("UltiTools"));
        doReturn(meta).when(plugin).getPluginMeta();
        setFile(plugin, jar.toFile());
        return plugin;
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    private static void setFile(Plugin plugin, File jar) throws Exception {
        var field = org.bukkit.plugin.java.JavaPlugin.class.getDeclaredField("file");
        field.setAccessible(true);
        field.set(plugin, jar);
    }

    /** Runs the action right after the modules note this event. */
    private static void onEvent(String event, Runnable action) {
        System.getProperties().put(Shop.EVENTS, new ArrayList<>(Shop.events()) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean add(String noted) {
                boolean added = super.add(noted);
                if (noted.startsWith(event)) {
                    action.run();
                }
                return added;
            }
        });
    }

    private JarLoader keep(JarLoader loader) {
        loaders.add(loader);
        return loader;
    }

    /** Packs the main class, what it extends and the plugin class. */
    private Path jar(String file, String name, String version, Class<?> main, String more) throws IOException {
        Path jar = folder.resolve(file);
        Files.createDirectories(jar.getParent());
        try (var out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry("plugin.yml"));
            out.write(("name: " + name + "\nversion: '" + version + "'\nmain: " + main.getName() + "\napi-version: 700\n" + more)
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            for (Class<?> type : new java.util.LinkedHashSet<>(List.of(main, Shop.class, NotingModule.class, ShopPlugin.class))) {
                String path = type.getName().replace('.', '/') + ".class";
                out.putNextEntry(new JarEntry(path));
                try (var code = type.getClassLoader().getResourceAsStream(path)) {
                    code.transferTo(out);
                }
            }
        }
        return jar;
    }
}
