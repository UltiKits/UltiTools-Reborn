package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.ModuleClassLoader;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.ModuleFileTransactions;
import com.ultikits.ultitools.utils.TestHelper;
import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import org.bukkit.Bukkit;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;

/** A module that uses something this server does not have starts, and the log says what it is. */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
@ExtendWith(FrameworkMessagesExtension.class)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class MissingOnServerTest {
    private static final String USES = " that this server (";

    @TempDir Path folder;
    private Path modules;
    private ModuleClassLoader loader;
    private final List<URL> libraries = new ArrayList<>();
    private final List<LogRecord> logs = Collections.synchronizedList(new ArrayList<>());
    private PluginManager manager;
    private Handler capture;

    @BeforeEach
    void setUp() throws IOException {
        modules = Files.createDirectory(folder.resolve("modules"));
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        TestHelper.mockUltiToolsVersion("7.19.0", framework -> {
            ModuleRegistrationFixture.framework(framework, folder.resolve("UltiTools").toFile());
            when(framework.getConfigManager()).thenReturn(new ConfigManager());
            when(framework.getDescription()).thenReturn(new PluginDescriptionFile("UltiTools", "7.19.0", "unused.Main"));
        });
        capture = new Handler() {
            @Override public void publish(LogRecord entry) { logs.add(entry); }
            @Override public void flush() { /* Nothing buffered. */ }
            @Override public void close() { /* Nothing held. */ }
        };
        Bukkit.getLogger().addHandler(capture);
    }

    @AfterEach
    void tearDown() throws Exception {
        Bukkit.getLogger().removeHandler(capture);
        useLoader(null);
        if (loader != null) {
            loader.close();
        }
        MockBukkitHelper.safeUnmock();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "void use(org.bukkit.Note note) { note.isLater(); }|Note.isLater",
            "java.util.function.Predicate<org.bukkit.Note> use() { return org.bukkit.Note::isLater; }|Note.isLater",
            "Object use() { return org.bukkit.Note.LATER; }|Note.LATER",
            "Object use() { return new org.bukkit.Note(\"later\"); }|new Note",
            "void use() { org.bukkit.LaterThing.use(); }|org.bukkit.LaterThing",
            "void use(org.bukkit.LaterThing.Part part) { }|org.bukkit.LaterThing",
            "void onLogin(org.bukkit.LaterThing later) { }|org.bukkit.LaterThing",
            "Object use() { return org.bukkit.GameMode.LATER; }|GameMode.LATER",
            "void use() { new org.bukkit.LaterBase() { }.inherited(); }|org.bukkit.LaterBase",
            "void use() { new org.bukkit.LaterRole() { }; }|org.bukkit.LaterRole"})
    void whatIsMissingIsNamedOnceAndTheModuleRuns(String member, String missing) throws Exception {
        jar("shop.jar", "Shop", helper(member));

        start();

        assertThat(running()).containsExactly("Shop");
        assertThat(manager.getStartProblems()).isEmpty();
        assertThat(warnings()).singleElement().asString().startsWith("[UltiTools-API] Module 'Shop' 1.0 uses 1 class, method or field"
                + USES + Bukkit.getName() + " " + Bukkit.getMinecraftVersion() + ", UltiTools 7.19.0) does not have")
                .contains("may not work (" + missing + "). ", "supports " + Bukkit.getName() + " " + Bukkit.getMinecraftVersion());
        assertThat(FrameworkMessages.plain(manager.missingOnServer(manager.getPluginList().getFirst()))).contains(missing);
    }

    @Test
    void manyAreCountedAndThreeAreShown() throws Exception {
        jar("shop.jar", "Shop", helper("""
                void use(org.bukkit.Note note) {
                    note.isLater();
                    note.isLater();
                    Object field = org.bukkit.Note.LATER;
                    new org.bukkit.Note("later");
                    org.bukkit.LaterThing.use();
                }"""));

        start();

        assertThat(warnings()).singleElement().asString().contains("uses 4 classes, methods or fields",
                "may not work (Note.LATER, Note.isLater, new Note, ...)");
    }

    @Test
    void aMemberThatAnOwnClassInheritsIsNamedByTheClassOfTheServer() throws Exception {
        jar("shop.jar", "Shop", helper("static class Own extends org.bukkit.Note { Own() { super(1); } void use() { isLater(); } }"));

        start();

        assertThat(warnings()).singleElement().asString().contains("may not work (Note.isLater). ");
    }

    @Test
    void whatOnlyUltiToolsLacksAsksForAnotherUltiTools() throws Exception {
        jar("shop.jar", "Shop", helper("void use() { com.ultikits.ultitools.api.LaterService.use(); }"));

        start();

        assertThat(warnings()).singleElement().asString().contains("com.ultikits.ultitools.api.LaterService", "Update UltiTools")
                .doesNotContain("server version that");
    }

    @Test
    void theApiTheModuleWasBuiltWithIsNamedIfTheJarTellsIt() throws Exception {
        var classes = new TreeMap<>(classes("Shop", helper("void use() { org.bukkit.LaterThing.use(); }")));
        classes.put("META-INF/maven/org.example/shop/pom.xml", """
                <project><properties><paper.version>26.9.1.build.4-stable</paper.version></properties><dependencies>
                <dependency><groupId>io.papermc.paper</groupId><artifactId>paper-api</artifactId>
                <version>${paper.version}</version></dependency></dependencies></project>""".getBytes(StandardCharsets.UTF_8));
        write("shop.jar", "Shop", classes);

        start();

        assertThat(warnings()).singleElement().asString().contains("It was built with the Paper 26.9.1 API.");
    }

    @Test
    void aModuleThatUsesOnlyWhatIsThereGetsNoWarning() throws Exception {
        jar("shop.jar", "Shop", helper("""
                enum Size { SMALL }
                record Price(org.bukkit.Material item, int amount) { }
                interface Named extends org.bukkit.Keyed { }
                static class Own extends org.bukkit.event.player.PlayerJoinEvent {
                    Own(org.bukkit.entity.Player player) { super(player, net.kyori.adventure.text.Component.empty()); }
                    String use() { return getPlayer().getName() + getEventName() + isAsynchronous() + hashCode(); }
                }
                Object use(org.bukkit.entity.Player player, Named named, Shop shop) throws Exception {
                    java.util.function.Function<org.bukkit.entity.Player, String> name = org.bukkit.entity.Player::getName;
                    org.bukkit.Material[] all = org.bukkit.Material.values().clone();
                    for (Object one : org.bukkit.Bukkit.getServer().audiences()) { one.toString(); }
                    player.sendMessage(net.kyori.adventure.text.Component.text("a").color(net.kyori.adventure.text.format.NamedTextColor.RED));
                    com.mojang.brigadier.builder.LiteralArgumentBuilder.literal("a").then(
                            com.mojang.brigadier.builder.LiteralArgumentBuilder.literal("b")).build();
                    return switch (all[0]) { case STONE -> all[0].ordinal(); default -> name.apply(player) + named.getKey()
                            + named.equals(shop) + shop.getPluginName() + new Price(all[0], 1) + Size.valueOf("SMALL").compareTo(Size.SMALL); };
                }"""));

        start();

        assertThat(running()).containsExactly("Shop");
        assertThat(warnings()).isEmpty();
    }

    @Test
    void librariesInTheJarAndOptionalPluginsAreNotItsOwnUse() throws Exception {
        String use = " { void use() { org.bukkit.LaterThing.use(); } }";
        jar("shop.jar", "Shop", "package org.library; public class Bundled" + use,
                "package org.example.shop.libs.menu; public class Relocated" + use,
                "package org.example.shop.hook; public class Hook extends net.milkbowl.vault.later.OptionalBase { void use() { optional(); } }");

        start();

        assertThat(running()).containsExactly("Shop");
        assertThat(warnings()).isEmpty();
    }

    /** The server loads the libraries of a {@code loader:} for a module; nothing says so in the JAR. */
    @Test
    void aLibraryThatOnlyTheLoaderOfTheModuleFindsIsThere() throws Exception {
        String library = "net/kyori/adventure/platform/Library.class";
        var classes = new TreeMap<>(classes("Shop", helper("void use() { net.kyori.adventure.platform.Library.use(); }"),
                "package net.kyori.adventure.platform; public class Library { public static void use() { } }"));
        Path jar = folder.resolve("library.jar");
        try (var out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry(library));
            out.write(classes.remove(library));
        }
        write("shop.jar", "Shop", classes);
        libraries.add(jar.toUri().toURL());

        start();

        assertThat(running()).containsExactly("Shop");
        assertThat(warnings()).isEmpty();
    }

    /** Its package name looks like the server's, but another plugin brings the class. */
    @ParameterizedTest
    @ValueSource(strings = {"depend: [Packets]", "softdepend: [Packets]", "depend: [Bridge]"})
    void aClassOfAPluginThatTheModuleDependsOnIsThere(String declared) throws Exception {
        useClassOfAnotherPlugin(declared + "\n");

        if (!declared.contains("Bridge")) { // Its loader would have to ask the one of Packets, as the server's does.
            assertThat(loader.loadClass("org.example.shop.parts.Helper").getMethod("use").invoke(null)).isEqualTo("of Packets");
        }
        assertThat(running()).containsExactly("Shop");
        assertThat(warnings()).isEmpty();
    }

    @Test
    void aClassOfAPluginThatTheModuleDoesNotDeclareIsMissing() throws Exception {
        useClassOfAnotherPlugin("");

        assertThat(warnings()).singleElement().asString().contains("(net.kyori.adventure.nbt.Tag)");
    }

    private void useClassOfAnotherPlugin(String declared) throws Exception {
        String tag = "net/kyori/adventure/nbt/Tag.class";
        var classes = new TreeMap<>(classes("Shop", helper("public static String use() { return net.kyori.adventure.nbt.Tag.use(); }"),
                "package net.kyori.adventure.nbt; public class Tag { public static String use() { return \"of Packets\"; } }"));
        ServerPlugins.add(folder, "Packets", Map.of(tag, classes.remove(tag)));
        ServerPlugins.add(folder, "Bridge", Map.of(), "Packets");
        write("shop.jar", "Shop", classes, declared);

        start();
    }

    /** The server's own class comes first, as when the module runs. */
    @Test
    void aCopyOfAServerClassInTheJarDoesNotHideWhatTheServerLacks() throws Exception {
        var classes = new TreeMap<>(classes("Shop", helper("void use(org.bukkit.Note note) { note.isLater(); }")));
        classes.putAll(NewerServer.compile(folder, "package org.bukkit; public class Note { public boolean isLater() { return true; } }"));
        write("shop.jar", "Shop", classes);

        start();

        assertThat(warnings()).singleElement().asString().contains("(Note.isLater)");
    }

    /** Their package names look like the server's, but no server has ever had them. */
    @ParameterizedTest
    @CsvSource({"net.md_5.bungee.api.plugin, Plugin", "co.aikar.commands, BaseCommand"})
    void aClassForAProxyOrOfAnOptionalLibraryIsNotOfTheServer(String name, String type) throws Exception {
        var classes = new TreeMap<>(classes("Shop",
                "package org.example.shop.hook; public class Hook extends " + name + "." + type + " { }",
                "package " + name + "; public class " + type + " { }"));
        classes.remove(name.replace('.', '/') + "/" + type + ".class");
        write("shop.jar", "Shop", classes);

        start();

        assertThat(running()).containsExactly("Shop");
        assertThat(warnings()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // Compilers catch the error for each constant of a switch.
            "int use(org.bukkit.GameMode mode) { switch (mode) { case CREATIVE: return 1; case LATER: return 2; default: return 0; } }",
            "Object use() { try { return org.bukkit.Note.LATER; } catch (NoSuchFieldError older) { return null; } }",
            "boolean use(org.bukkit.Note note) { try { return note.isLater(); } catch (NoSuchMethodError older) { return false; } }",
            "void use() { try { org.bukkit.LaterThing.use(); } catch (NoClassDefFoundError older) { } }",
            "void use() { try { org.bukkit.LaterThing.use(); } catch (LinkageError older) { } }",
            "boolean use(org.bukkit.Note note) { try { return note.isLater(); } catch (LinkageError older) { return false; } }",
            "boolean use(org.bukkit.Note note) { try { return note.isLater(); } catch (IncompatibleClassChangeError older) { return false; } }",
            "Object use() { try { return org.bukkit.Note.LATER; } catch (IncompatibleClassChangeError older) { return null; } }"})
    void whatTheModuleIsReadyToMissIsNotNamed(String member) throws Exception {
        jar("shop.jar", "Shop", helper(member));

        start();

        assertThat(running()).containsExactly("Shop");
        assertThat(warnings()).isEmpty();
    }

    @Test
    void aClassThatIsReadyToMissAFieldStillNeedsItsMethods() throws Exception {
        jar("shop.jar", "Shop", helper("""
                Object use(org.bukkit.Note note) {
                    try { return org.bukkit.Note.LATER; } catch (NoSuchFieldError older) { return note.isLater(); }
                }"""));

        start();

        assertThat(warnings()).singleElement().asString().contains("may not work (Note.isLater). ");
    }

    /** The first error is not one for a missing class, and the others also catch what has nothing to do with the server. */
    @ParameterizedTest
    @ValueSource(strings = {"IncompatibleClassChangeError", "Error", "Throwable"})
    void catchingAnotherErrorIsNoSignOfBeingReady(String error) throws Exception {
        jar("shop.jar", "Shop", helper("void use() { try { org.bukkit.LaterThing.use(); } catch (" + error + " older) { } }"));

        start();

        assertThat(warnings()).singleElement().asString().contains("(org.bukkit.LaterThing)");
    }

    @Test
    void oneClassThatIsReadyDoesNotSpeakForAnother() throws Exception {
        jar("shop.jar", "Shop", "package org.example.shop; class A { boolean use(org.bukkit.Note note) {"
                + " try { return note.isLater(); } catch (NoSuchMethodError older) { return false; } } }",
                "package org.example.shop; class B { boolean use(org.bukkit.Note note) { return note.isLater(); } }");

        start();

        assertThat(warnings()).singleElement().asString().contains("(Note.isLater)");
    }

    @Test
    void eachModuleHasItsOwnWarning() throws Exception {
        jar("a-bank.jar", "Bank", helper("void use() { org.bukkit.LaterThing.use(); }", "Bank"));
        jar("b-good.jar", "Good", helper("void use() { }", "Good"));
        jar("c-shop.jar", "Shop", helper("void use(org.bukkit.Note note) { note.isLater(); }"));

        start();

        assertThat(running()).containsExactly("Bank", "Good", "Shop");
        assertThat(warnings()).hasSize(2).satisfiesExactly(
                first -> assertThat(first).contains("Module 'Bank'"), second -> assertThat(second).contains("Module 'Shop'"));
    }

    /** It did not start, so its one message is the failure, and that says what to do about it. */
    @Test
    void aModuleThatFailsBecauseOfItIsReportedOnceWithTheAdvice() throws Exception {
        write("a-role.jar", "Role", NewerServer.compile(folder, """
                package org.example.role;
                public class Role extends com.ultikits.ultitools.abstracts.UltiToolsPlugin implements org.bukkit.LaterRole {
                    public boolean registerSelf() { return true; }
                }"""));
        write("b-start.jar", "Start", NewerServer.compile(folder, """
                package org.example.start;
                public class Start extends com.ultikits.ultitools.abstracts.UltiToolsPlugin {
                    public boolean registerSelf() { return new org.bukkit.Note(1).isLater(); }
                }"""));
        write("c-tune.jar", "Tune", NewerServer.compile(folder, """
                package org.example.tune;
                public class Tune extends com.ultikits.ultitools.abstracts.UltiToolsPlugin {
                    public boolean registerSelf() { return org.bukkit.Note.LATER == null; }
                }"""));
        jar("d-good.jar", "Good", helper("void use() { }", "Good"));

        start();

        assertThat(running()).containsExactly("Good");
        assertThat(warnings()).isEmpty();
        assertThat(manager.getStartProblems()).hasSize(3).allSatisfy(problem -> {
            assertThat(problem.getKind()).isEqualTo(StartProblem.Kind.SERVER);
            String advice = FrameworkMessages.plain(problem.getAdvice());
            assertThat(advice).contains(Bukkit.getMinecraftVersion());
            assertThat(messages()).filteredOn(line -> line.contains("How to fix: " + advice)).hasSize(3);
        });
        assertThat(manager.getStartProblems()).extracting(StartProblem::getReason).satisfiesExactlyInAnyOrder(
                role -> assertThat(role).startsWith("[ULTI-6019] ").endsWith("Class 'org.bukkit.LaterRole' is not available to modules."),
                start -> assertThat(start).contains("org.bukkit.Note.isLater"), tune -> assertThat(tune).contains("LATER"));
    }

    @Test
    void aModuleForANewerJavaIsSkippedWithOneSentence() throws Exception {
        var newer = new TreeMap<>(classes("Shop"));
        newer.get("org/example/shop/Shop.class")[7] = 99;
        write("a-newer.jar", "Shop", newer);
        jar("b-good.jar", "Good", helper("void use() { }", "Good"));

        start();

        int running = Runtime.version().feature();
        String advice = "It needs Java 55, but this server runs on Java " + running + ". Run the server on Java 55, or ask the author for"
                + " a version built for Java " + running + ", then restart the server.";
        assertThat(running()).containsExactly("Good");
        assertThat(logs).filteredOn(entry -> entry.getMessage().contains("a-newer.jar")).singleElement().satisfies(entry -> {
            assertThat(entry.getMessage()).contains("[ULTI-6012]", "How to fix: " + advice).doesNotContain("class file version");
            assertThat(entry.getThrown()).isNull();
        });
        assertThat(manager.getStartProblems()).singleElement().satisfies(problem -> {
            assertThat(problem.getKind()).isEqualTo(StartProblem.Kind.JAVA);
            assertThat(FrameworkMessages.plain(problem.getAdvice())).isEqualTo(advice);
        });
    }

    @Test
    void aFailingCheckChangesNothing() throws Exception {
        var damaged = new TreeMap<>(classes("Bank"));
        damaged.put("org/example/bank/Damaged.class", new byte[] {1, 2, 3});
        write("a-bank.jar", "Bank", damaged);
        jar("b-shop.jar", "Shop", helper("void use() { org.bukkit.LaterThing.use(); }"));

        start();

        assertThat(running()).containsExactly("Bank", "Shop");
        assertThat(warnings()).singleElement().asString().contains("Module 'Shop'");
        assertThat(logs).filteredOn(entry -> entry.getMessage().contains("Could not check")).singleElement()
                .satisfies(entry -> assertThat(entry.getLevel()).isEqualTo(Level.FINE));
    }

    @Test
    void theServerThreadDoesNotWaitForTheCheck() throws Exception {
        jar("shop.jar", "Shop", helper("void use() { org.bukkit.LaterThing.use(); }"));
        var waiting = new ArrayList<Runnable>();

        start(waiting::add);

        assertThat(running()).containsExactly("Shop");
        assertThat(warnings()).isEmpty();
        assertThat(waiting).hasSize(1);
        // Unloaded in the meantime: nobody needs to hear about it any more.
        manager.unregister(manager.getPluginList().getFirst());
        waiting.getFirst().run();
        assertThat(warnings()).isEmpty();
    }

    // ------------------------------------------------------------------------------------------ the start

    private void start() throws Exception {
        start(Runnable::run);
    }

    private void start(java.util.concurrent.Executor background) throws Exception {
        List<URL> urls = new ArrayList<>(libraries);
        var admission = new ModuleJarAdmission();
        for (File jar : ModuleFileTransactions.moduleJars(modules.toFile())) {
            admission.inspect(jar);
            urls.add(jar.toURI().toURL());
        }
        loader = ModuleClassLoader.create(urls.toArray(new URL[0]), getClass().getClassLoader());
        ServerPlugins.join(loader, admission);
        useLoader(loader);
        manager = new PluginManager(admission);
        manager.referenceCheck = new ReferenceCheck(manager, background);
        manager.classLoader = loader;
        logs.clear();
        assertThat(manager.discoverModuleClasses(modules.toFile())).isTrue();
        manager.loadDiscoveredModules();
    }

    private List<String> running() {
        return manager.getPluginList().stream().map(UltiToolsPlugin::getPluginName).toList();
    }

    private List<String> messages() {
        return logs.stream().map(LogRecord::getMessage).toList();
    }

    private List<String> warnings() {
        return messages().stream().filter(line -> line.contains(USES)).toList();
    }

    // ------------------------------------------------------------------------------------------ the JARs

    private static String helper(String members) {
        return helper(members, "Shop");
    }

    private static String helper(String members, String module) {
        return "package org.example." + module.toLowerCase(java.util.Locale.ROOT) + ".parts; import org.example."
                + module.toLowerCase(java.util.Locale.ROOT) + "." + module + "; public class Helper { " + members + " }";
    }

    private Map<String, byte[]> classes(String name, String... others) throws IOException {
        var sources = new ArrayList<>(List.of(others));
        sources.add("package org.example." + name.toLowerCase(java.util.Locale.ROOT) + "; public class " + name
                + " extends com.ultikits.ultitools.abstracts.UltiToolsPlugin { public boolean registerSelf() { return true; } }");
        return NewerServer.compile(folder, sources.toArray(String[]::new));
    }

    private void jar(String file, String name, String... others) throws IOException {
        write(file, name, classes(name, others));
    }

    private void write(String file, String name, Map<String, byte[]> entries) throws IOException {
        write(file, name, entries, "");
    }

    private void write(String file, String name, Map<String, byte[]> entries, String more) throws IOException {
        try (var out = new JarOutputStream(Files.newOutputStream(modules.resolve(file)))) {
            out.putNextEntry(new JarEntry("plugin.yml"));
            out.write(("name: " + name + "\nversion: '1.0'\nmain: org.example." + name.toLowerCase(java.util.Locale.ROOT) + "." + name
                    + "\napi-version: 700\n" + more).getBytes(StandardCharsets.UTF_8));
            for (var entry : entries.entrySet()) {
                out.putNextEntry(new JarEntry(entry.getKey()));
                out.write(entry.getValue());
            }
        }
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // The module class loader is a private field of UltiTools.
    private static void useLoader(URLClassLoader moduleLoader) throws Exception {
        if (UltiTools.getInstance() != null) {
            var field = UltiTools.class.getDeclaredField("ultiToolsClassLoader");
            field.setAccessible(true);
            field.set(UltiTools.getInstance(), moduleLoader);
        }
    }
}
