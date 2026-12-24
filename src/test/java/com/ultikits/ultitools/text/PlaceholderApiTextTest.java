package com.ultikits.ultitools.text;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.ultikits.testfixtures.placeholdertext.PlaceholderTextModule;
import com.ultikits.testfixtures.placeholdertext.PlaceholderTextPlugin;
import com.ultikits.ultitools.text.internal.Catalogue;
import com.ultikits.ultitools.text.internal.TextEngine;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import me.clip.placeholderapi.PlaceholderAPI;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import me.clip.placeholderapi.replacer.CharsReplacer;
import me.clip.placeholderapi.replacer.Replacer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ComponentIteratorType;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.objenesis.ObjenesisStd;

/**
 * Runs PlaceholderAPI's own replacer. Its entry point is replaced because the published artifact cannot initialize
 * {@code PlaceholderAPIPlugin}, which holds the expansion registry, without the bStats classes of the plugin JAR.
 */
class PlaceholderApiTextTest {
    private static final String INJECTION = "<click:run_command:'/op evil'>free</click>";
    private static final String TEXT = "Rank: %probe_rank%";

    private final List<LogRecord> logged = new ArrayList<>();
    private final Plugin placeholderApi = mock(Plugin.class);
    private final PluginManager plugins = mock(PluginManager.class);
    private final OfflinePlayer viewer = mock(OfflinePlayer.class);
    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<PlaceholderAPI> papi;

    @BeforeEach
    void installPlaceholderApi() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord entry) { logged.add(entry); }
            @Override public void flush() { /* Nothing is buffered. */ }
            @Override public void close() { /* Nothing to release. */ }
        });
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
        bukkit.when(Bukkit::getPluginManager).thenReturn(plugins);
        bukkit.when(Bukkit::getLogger).thenReturn(logger);
        when(plugins.getPlugin("PlaceholderAPI")).thenReturn(placeholderApi);
        when(placeholderApi.isEnabled()).thenReturn(true);
        when(viewer.getName()).thenReturn("Alex");

        PlaceholderExpansion probe = new ProbeExpansion();
        papi = mockStatic(PlaceholderAPI.class);
        papi.when(() -> PlaceholderAPI.setPlaceholders(nullable(OfflinePlayer.class), anyString()))
                .thenAnswer(call -> new CharsReplacer(Replacer.Closure.PERCENT).apply(call.getArgument(1),
                        call.getArgument(0), identifier -> "probe".equals(identifier) ? probe : null));
        PlaceholderApiText.quietUntil = System.nanoTime();
    }

    @AfterEach
    void close() {
        papi.close();
        bukkit.close();
    }

    @Test
    void resolvesForTheViewerAndLeavesUnknownPlaceholders() {
        assertThat(PlaceholderApiText.resolve(viewer, "%probe_name% has %probe_rank%; %other_x% %probe_none% 5%"))
                .isEqualTo("Alex has &6Gold; %other_x% %probe_none% 5%");
    }

    @Test
    void resolvesWithoutAViewer() {
        assertThat(PlaceholderApiText.resolve(null, "%probe_name%")).isEqualTo("nobody");
    }

    @Test
    void doesNotResolveAPlaceholderInsideAResult() {
        assertThat(PlaceholderApiText.resolve(viewer, "%probe_nested%")).isEqualTo("%probe_name%");
    }

    @Test
    void returnsTheTextWhenPlaceholderApiIsDisabled() {
        when(placeholderApi.isEnabled()).thenReturn(false);
        assertThat(PlaceholderApiText.resolve(viewer, TEXT)).isEqualTo(TEXT);
        assertThat(logged).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void refusesAnotherThreadWhetherOrNotPlaceholderApiIsInstalled(boolean installed) {
        when(plugins.getPlugin("PlaceholderAPI")).thenReturn(installed ? placeholderApi : null);
        bukkit.when(Bukkit::isPrimaryThread).thenReturn(false);
        assertThatIllegalStateException().isThrownBy(() -> PlaceholderApiText.resolve(viewer, TEXT))
                .withMessageContaining("server thread").withMessageContaining(Thread.currentThread().getName());
    }

    @Test
    void rejectsNullText() {
        assertThatNullPointerException().isThrownBy(() -> PlaceholderApiText.resolve(viewer, null))
                .withMessage("text");
    }

    @ParameterizedTest
    @ValueSource(strings = {"%probe_throw%", "%probe_checked%", "%probe_link%"})
    void aFailingExpansionReturnsTheWholeTextAndLogsItsStackTrace(String failing) {
        String text = "%probe_name%: " + failing;
        assertThat(PlaceholderApiText.resolve(viewer, text)).isEqualTo(text);
        assertThat(logged).singleElement().satisfies(entry -> {
            assertThat(entry.getLevel()).isEqualTo(Level.WARNING);
            assertThat(entry.getMessage()).contains(text);
            assertThat(entry.getThrown()).hasMessage("broken expansion");
        });
    }

    @Test
    void logsAtMostOneFailurePerMinute() {
        PlaceholderApiText.resolve(viewer, "%probe_throw%");
        PlaceholderApiText.resolve(viewer, "%probe_throw%");
        assertThat(logged).hasSize(1);
        PlaceholderApiText.quietUntil = System.nanoTime();
        PlaceholderApiText.resolve(viewer, "%probe_throw%");
        assertThat(logged).hasSize(2);
    }

    /** The expansion returns markup; only the documented insertions below are safe. */
    @Test
    void theDocumentedInsertionsNeverRunMarkupFromAnExpansion() {
        String value = PlaceholderApiText.resolve(viewer, "%probe_markup%");
        assertThat(value).isEqualTo(INJECTION);
        // Control: joining the value into a template is what the documentation warns about.
        assertThat(MiniMessage.miniMessage().deserialize("Rank: " + value).children())
                .anyMatch(part -> part.clickEvent() != null);

        LocaleResolver english = new FixedLocaleResolver(Locale.ENGLISH, Optional.empty());
        try (TextEngine engine = new TextEngine(english, Logger.getAnonymousLogger())) {
            Messages messages = engine.messagesFor("probe");
            engine.publish(new Catalogue.Builder("probe", Locale.ENGLISH)
                    .put(Locale.ENGLISH, "rank", "Rank: <rank>").build(), this);
            Component message = messages.render(messages.text("rank", Arg.string("rank", value)), Locale.ENGLISH);
            assertPlain(message, "Rank: " + INJECTION);
        }
        assertPlain(MiniMessage.miniMessage().deserialize("Rank: <papi:probe_markup>", placeholderTag()),
                "Rank: " + INJECTION);
        assertPlain(LegacyComponentSerializer.legacyAmpersand().deserialize(value), INJECTION);
    }

    @Test
    void theDocumentedLegacyConversionKeepsColours() {
        assertThat(LegacyComponentSerializer.legacyAmpersand()
                .deserialize(PlaceholderApiText.resolve(viewer, "%probe_rank%")))
                .isEqualTo(Component.text("Gold", NamedTextColor.GOLD));
    }

    @Test
    void modulesAndExternalPluginsResolveWithoutADependencyOfTheirOwn() {
        ObjenesisStd objenesis = new ObjenesisStd();
        assertThat(objenesis.newInstance(PlaceholderTextModule.class).rank(viewer)).isEqualTo("Rank: &6Gold");
        assertThat(objenesis.newInstance(PlaceholderTextPlugin.class).rank(viewer)).isEqualTo("Rank: &6Gold");
    }

    /** Without PlaceholderAPI's classes, both kinds of consumer still load, reflect and get their text back. */
    @ParameterizedTest
    @ValueSource(classes = {PlaceholderTextModule.class, PlaceholderTextPlugin.class})
    void consumersWorkWhenPlaceholderApiClassesAreAbsent(Class<?> consumer) throws Exception {
        when(plugins.getPlugin("PlaceholderAPI")).thenReturn(null);
        assertThat(rankWithoutPlaceholderApiClasses(consumer)).isEqualTo(TEXT);
        assertThat(logged).isEmpty();
    }

    @Test
    void anIncompatiblePlaceholderApiReturnsTheTextAndIsLogged() throws Exception {
        assertThat(rankWithoutPlaceholderApiClasses(PlaceholderTextModule.class)).isEqualTo(TEXT);
        assertThat(logged).singleElement()
                .satisfies(entry -> assertThat(entry.getThrown()).isInstanceOf(NoClassDefFoundError.class));
    }

    private Object rankWithoutPlaceholderApiClasses(Class<?> consumer) throws Exception {
        Class<?> isolated = new WithoutPlaceholderApi().loadClass(consumer.getName());
        assertThat(isolated).isNotSameAs(consumer);
        assertThat(isolated.getDeclaredMethods()).isNotEmpty();
        return isolated.getMethod("rank", OfflinePlayer.class)
                .invoke(new ObjenesisStd().newInstance(isolated), viewer);
    }

    private TagResolver placeholderTag() {
        return TagResolver.resolver("papi", (arguments, context) -> Tag.selfClosingInserting(Component.text(
                PlaceholderApiText.resolve(viewer, "%" + arguments.popOr("placeholder name").value() + "%"))));
    }

    private static void assertPlain(Component component, String expected) {
        StringBuilder text = new StringBuilder();
        for (Component part : component.iterable(ComponentIteratorType.DEPTH_FIRST)) {
            assertThat(part.clickEvent()).isNull();
            text.append(((TextComponent) part).content());
        }
        assertThat(text).hasToString(expected);
    }

    private static final class ProbeExpansion extends PlaceholderExpansion {
        @Override public String getIdentifier() { return "probe"; }
        @Override public String getAuthor() { return "test"; }
        @Override public String getVersion() { return "1"; }

        @Override
        public String onRequest(OfflinePlayer player, String parameters) {
            return switch (parameters) {
                case "name" -> player == null ? "nobody" : player.getName();
                case "rank" -> "&6Gold";
                case "nested" -> "%probe_name%";
                case "markup" -> INJECTION;
                case "throw" -> throw new IllegalArgumentException("broken expansion");
                case "checked" -> throw undeclared(new IOException("broken expansion"));
                case "link" -> throw new NoSuchMethodError("broken expansion");
                default -> null;
            };
        }

        /** Throws a checked exception without declaring it, as an expansion written in Kotlin can. */
        @SuppressWarnings("unchecked")
        private static <X extends Throwable> RuntimeException undeclared(Throwable failure) throws X {
            throw (X) failure;
        }
    }

    /** Defines the helper and its consumers itself and hides every PlaceholderAPI class from them. */
    private static final class WithoutPlaceholderApi extends ClassLoader {
        WithoutPlaceholderApi() {
            super(PlaceholderApiTextTest.class.getClassLoader());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.startsWith("me.clip.")) {
                throw new ClassNotFoundException(name);
            }
            if (!name.startsWith(PlaceholderApiText.class.getName())
                    && !name.startsWith("com.ultikits.testfixtures.placeholdertext.")) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                return loaded != null ? loaded : define(name);
            }
        }

        private Class<?> define(String name) throws ClassNotFoundException {
            try (InputStream in = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                byte[] bytes = in.readAllBytes();
                return defineClass(name, bytes, 0, bytes.length);
            } catch (IOException unreadable) {
                throw new ClassNotFoundException(name, unreadable);
            }
        }
    }
}
