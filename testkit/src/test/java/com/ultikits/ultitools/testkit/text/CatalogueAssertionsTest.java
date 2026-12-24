package com.ultikits.ultitools.testkit.text;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.ultikits.ultitools.UltiTools;

import fixture.catalogue.CatalogueModule;
import fixture.catalogue.CataloguePlugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CatalogueAssertionsTest {
    @TempDir private Path root;
    private final List<URLClassLoader> loaders = new ArrayList<>();

    @AfterEach
    void closeLoaders() throws IOException {
        for (var loader : loaders) {
            loader.close();
        }
    }

    @Test
    void acceptsMatchingFilesFromAModuleAndAnExternalPlugin() throws IOException {
        for (Class<?> type : List.of(CatalogueModule.class, CataloguePlugin.class)) {
            var project = project(type, "en", "shop: {bought: '<green>Bought <count:\"#,##0\"> of <item></green>'}",
                    "zh", "shop.bought: '<item> x<count>'");
            assertThatCode(() -> CatalogueAssertions.of(project).requireLocales("en", "zh")
                    .sameKeysInEveryLocale().sameArgumentsInEveryLocale().everyValueParses()).doesNotThrowAnyException();
        }
    }

    @Test
    void acceptsTheFrameworksOwnFiles() {
        assertThatCode(() -> CatalogueAssertions.of(UltiTools.class).requireLocales("en", "zh")
                .sameKeysInEveryLocale().sameArgumentsInEveryLocale().everyValueParses()).doesNotThrowAnyException();
    }

    @Test
    void readsThePackagedJar() throws IOException {
        Path directory = write(CataloguePlugin.class, "en", "hello: Hi", "zh", "bye: Bye");
        Path jar = root.resolve("plugin.jar");
        try (var zip = FileSystems.newFileSystem(jar, Map.of("create", "true")); var files = Files.walk(directory)) {
            for (Path file : files.toList()) {
                Path target = zip.getPath("/" + directory.relativize(file).toString().replace('\\', '/'));
                if (Files.isDirectory(file)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(file, target);
                }
            }
        }
        var project = load(CataloguePlugin.class, jar);
        assertThatThrownBy(() -> CatalogueAssertions.of(project).sameKeysInEveryLocale())
                .isInstanceOf(AssertionError.class).hasMessageContainingAll("en lacks bye", "zh lacks hello");
    }

    @Test
    void readsMessagesBesideASeparateDescriptor() throws IOException {
        assertReadsSeparateResources(CatalogueModule.class, "plugin.yml");
        assertReadsSeparateResources(CataloguePlugin.class, "plugin.yml");
        assertReadsSeparateResources(CataloguePlugin.class, "paper-plugin.yml");
    }

    private void assertReadsSeparateResources(Class<?> type, String descriptor) throws IOException {
        Path classes = write(type);
        Path resources = Files.createTempDirectory(root, "resources");
        Files.writeString(resources.resolve(descriptor), "name: Split\nmain: " + type.getName());
        Files.writeString(Files.createDirectory(resources.resolve("messages")).resolve("en.yml"), "hello: Hi");
        assertThatCode(() -> CatalogueAssertions.of(load(type, classes, resources)).requireLocales("en"))
                .as(type.getSimpleName() + " with " + descriptor).doesNotThrowAnyException();
    }

    @Test
    void reportsEveryMissingLocale() throws IOException {
        var assertions = CatalogueAssertions.of(project(CatalogueModule.class, "en", "hello: Hi"));
        assertThatThrownBy(() -> assertions.requireLocales("en", "zh", "fr_CA")).isInstanceOf(AssertionError.class)
                .hasMessageContaining("Missing zh, fr_CA").hasMessageContaining("found en");
        assertThatThrownBy(assertions::requireLocales).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> assertions.requireLocales("english")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("english");
    }

    @Test
    void reportsEveryMissingKeyInEitherDirection() throws IOException {
        var project = project(CatalogueModule.class, "en", "a: A\nb: B\nc: C", "zh", "c: C\nd: D");
        assertThatThrownBy(() -> CatalogueAssertions.of(project).sameKeysInEveryLocale())
                .isInstanceOf(AssertionError.class).hasMessageContainingAll("en lacks d", "zh lacks a, b");
    }

    @Test
    void aRegionalFileMayOmitKeysThatItsLanguageDefines() throws IOException {
        var project = project(CatalogueModule.class, "en", "a: A\nb: B", "zh", "a: A\nb: B", "zh_TW", "a: A");
        assertThatCode(() -> CatalogueAssertions.of(project).requireLocales("zh-tw").sameKeysInEveryLocale())
                .doesNotThrowAnyException();
        var extra = project(CatalogueModule.class, "en", "a: A", "zh", "a: A", "zh_TW", "b: B");
        assertThatThrownBy(() -> CatalogueAssertions.of(extra).sameKeysInEveryLocale())
                .isInstanceOf(AssertionError.class).hasMessageContainingAll("en lacks b", "zh lacks b")
                .hasMessageNotContaining("zh_TW lacks");
    }

    @Test
    void comparesArgumentNamesWhereverTheRendererReplacesThem() throws IOException {
        String english = """
                renamed: '<red>Hello, <player>!</red>'
                hover: '<hover:show_text:"By <author>">Info</hover>'
                choice: "<n:choice:'0#none|1#one <item>|1<<n> items'>"
                builtin: 'Score: <score>'
                same: '<b><Player></b> <n>'
                """;
        String chinese = """
                renamed: '<red>Hello, <name>!</red>'
                hover: 'Info'
                choice: '<n>'
                builtin: 'Score:'
                same: '<n:"0.0"> \\<literal> <player>'
                """;
        var project = project(CataloguePlugin.class, "en", english, "zh", chinese);
        assertThatThrownBy(() -> CatalogueAssertions.of(project).sameArgumentsInEveryLocale())
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("renamed: en uses <player>; zh uses <name>")
                .hasMessageContaining("hover: en uses <author>; zh uses no arguments")
                .hasMessageContaining("choice: en uses <item>, <n>; zh uses <n>")
                .hasMessageContaining("builtin: en uses <score>; zh uses no arguments")
                .hasMessageNotContaining("same:");
    }

    @Test
    void ignoresPlaceholdersThatTheRendererLeavesAlone() throws IOException {
        var project = project(CatalogueModule.class,
                "en", "command: \"<click:suggest_command:'/msg <player> '><name></click>\"",
                "zh", "command: \"<name> <click:suggest_command:'/msg <target:yyyy> '>go</click>\"");
        assertThatCode(() -> CatalogueAssertions.of(project).sameArgumentsInEveryLocale().everyValueParses())
                .doesNotThrowAnyException();
    }

    @Test
    void findsArgumentsInsideColourEffectsAndTranslatedText() throws IOException {
        var project = project(CatalogueModule.class,
                "en", "gradient: '<gradient:red:blue>Hi <player></gradient>'\nlang: \"<lang:some.key:'<item>'>\"",
                "zh", "gradient: 'Hi'\nlang: 'Item'");
        assertThatThrownBy(() -> CatalogueAssertions.of(project).sameArgumentsInEveryLocale())
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("gradient: en uses <player>; zh uses no arguments")
                .hasMessageContaining("lang: en uses <item>; zh uses no arguments");
    }

    @Test
    void explainsWhyABuiltInTagIsRejected() throws IOException {
        var project = project(CatalogueModule.class, "en", "value: '<color:nope>x</color>'");
        assertThatThrownBy(() -> CatalogueAssertions.of(project).everyValueParses())
                .isInstanceOf(AssertionError.class).hasMessageContaining("en value: Invalid tag <color>: ")
                .hasMessageContaining("nope").hasMessageNotContaining("as a number");
    }

    @Test
    void reportsTextTheRendererCannotApply() throws IOException {
        for (String template : List.of("\u00a7aHello", "<n:'#0;0;0;'>", "<when:'yyyy-bb'>", "<n:choice>", "<n:choice:'zero'>",
                "<n:choice:'0#none|5#\u00a7afive'>", "<n:choice:'0#none|5#<m:bad>'>", "<n:'0':'0':'0'>",
                "<hover:show_txt:'x'>go</hover>")) {
            var project = project(CatalogueModule.class, "en", "fine: Hello", "zh", "broken: |-\n  " + template);
            assertThatThrownBy(() -> CatalogueAssertions.of(project).everyValueParses()).as(template)
                    .isInstanceOf(AssertionError.class).hasMessageContaining("zh broken: ").hasMessageNotContaining("fine");
        }
    }

    @Test
    void anUnparsableTemplateAlsoFailsTheArgumentComparison() throws IOException {
        var project = project(CatalogueModule.class, "en", "hello: '<name>'", "zh", "hello: '\u00a7a<name>'");
        assertThatThrownBy(() -> CatalogueAssertions.of(project).sameArgumentsInEveryLocale())
                .isInstanceOf(AssertionError.class).hasMessageContaining("zh hello: ");
    }

    @Test
    void acceptsEveryDocumentedFormat() throws IOException {
        for (String template : List.of("<n>", "<n:'#,##0.00'>", "<n:'de-DE':'#,##0.00'>", "<when:'d MMMM yyyy HH:mm z'>",
                "<n:choice:'0#none|1#one|1<<n:\"0.0\"> <item>'>", "<green>unclosed", "\\<literal>",
                "<click:run_command:'/x'>go</click>")) {
            var project = project(CatalogueModule.class, "en", "value: |-\n  " + template);
            assertThatCode(() -> CatalogueAssertions.of(project).everyValueParses()).as(template).doesNotThrowAnyException();
        }
    }

    @Test
    void refusesFilesTheFrameworkWouldSkipAndProjectsWithoutMessages() throws IOException {
        var malformed = project(CatalogueModule.class, "en", "hello: Hi", "zh", "hello: [");
        assertThatThrownBy(() -> CatalogueAssertions.of(malformed)).isInstanceOf(AssertionError.class)
                .hasMessageContaining("zh.yml");
        for (var empty : List.of(project(CatalogueModule.class), project(CatalogueModule.class, "en", ""))) {
            assertThatThrownBy(() -> CatalogueAssertions.of(empty)).isInstanceOf(AssertionError.class)
                    .hasMessageContaining("No messages");
        }
        assertThatThrownBy(() -> CatalogueAssertions.of(String.class)).isInstanceOf(IllegalArgumentException.class);
    }

    private Class<?> project(Class<?> type, String... localesAndYaml) throws IOException {
        return load(type, write(type, localesAndYaml));
    }

    private Path write(Class<?> type, String... localesAndYaml) throws IOException {
        Path directory = Files.createTempDirectory(root, "project");
        String classFile = type.getName().replace('.', '/') + ".class";
        Path target = directory.resolve(classFile);
        Files.createDirectories(target.getParent());
        try (var input = type.getClassLoader().getResourceAsStream(classFile)) {
            Files.copy(input, target);
        }
        for (int i = 0; i < localesAndYaml.length; i += 2) {
            Path messages = Files.createDirectories(directory.resolve("messages"));
            Files.writeString(messages.resolve(localesAndYaml[i] + ".yml"), localesAndYaml[i + 1]);
        }
        return directory;
    }

    /** Defines the fixture class from the given root instead of the shared test output. */
    private Class<?> load(Class<?> type, Path... roots) {
        try {
            var urls = new URL[roots.length];
            for (int i = 0; i < roots.length; i++) {
                urls[i] = roots[i].toUri().toURL();
            }
            var loader = new URLClassLoader(urls, type.getClassLoader()) {
                @Override
                protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                    if (!name.equals(type.getName())) {
                        return super.loadClass(name, resolve);
                    }
                    var loaded = findLoadedClass(name);
                    return loaded == null ? findClass(name) : loaded;
                }
            };
            loaders.add(loader);
            var loaded = loader.loadClass(type.getName());
            assertThat(loaded).isNotSameAs(type);
            return loaded;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        } catch (ClassNotFoundException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
