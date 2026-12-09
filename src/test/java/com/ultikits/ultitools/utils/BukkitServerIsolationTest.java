package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.Extension;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.ultikits.ultitools.UltiTools;

/** Exercises the real fixture lifecycle, without relying on Surefire to pick an unlucky order. */
@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Invokes package-private test lifecycles and restores this probe's state.
class BukkitServerIsolationTest {
    private static final Pattern SERVER_INSTALL = Pattern.compile(
            "\\bBukkit\\s*\\.\\s*setServer\\s*\\(|" + reflectiveFixtureWrite("Bukkit", "server"));
    private static final Pattern SINGLETON_INSTALL = Pattern.compile(
            "\\b(?:mockUltiToolsInstance\\s*\\(|new\\s+V2StubSession\\s*\\(|"
                    + "UltiTools\\s*\\.\\s*class\\s*\\.\\s*getDeclaredField\\s*\\(\\s*\"ultiTools\"\\s*\\)|"
                    + "setField\\s*\\(\\s*\"ultiTools\"\\s*,)|" + reflectiveFixtureWrite("UltiTools", "ultiTools"));

    private static String reflectiveFixtureWrite(String owner, String fieldName) {
        String fieldArguments = "\\s*" + owner + "\\s*\\.\\s*class\\s*,\\s*\"" + fieldName + "\"\\s*";
        String lookup = "field\\s*\\(" + fieldArguments + "\\)";
        String set = "\\s*\\.\\s*set\\s*\\(";
        return "\\b(?:setStaticField\\s*\\(" + fieldArguments + ",|" + lookup + set
                + "|Field\\s+(?<fixtureField>\\p{javaJavaIdentifierStart}\\p{javaJavaIdentifierPart}*)\\s*=\\s*"
                + lookup + "\\s*;(?s:.*?)\\b\\k<fixtureField>" + set + ")";
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "com.ultikits.ultitools.interfaces.impl.data.json.SimpleJsonDataOperatorTest",
            "com.ultikits.ultitools.manager.JdbcTransactionalParticipationTest"
    })
    void bareServerFixtureRestoresThePreviousServer(String className) throws Exception {
        Class<?> owner = loadTestClass(className);
        Field server = Bukkit.class.getDeclaredField("server");
        server.setAccessible(true);
        Server outer = Bukkit.getServer();
        Server previous = mock(Server.class);
        List<Extension> extensions = extensions(owner);
        ExtensionContext context = context();
        try {
            server.set(null, previous);
            for (Extension extension : extensions) {
                if (extension instanceof BeforeAllCallback) {
                    ((BeforeAllCallback) extension).beforeAll(context);
                }
            }
            server.set(null, null);
            lifecycle(owner, BeforeAll.class);
            assertThat(Bukkit.getServer()).as("control: the owner's fixture installed a server").isNotNull();
            lifecycle(owner, AfterAll.class);
            for (int index = extensions.size() - 1; index >= 0; index--) {
                Extension extension = extensions.get(index);
                if (extension instanceof AfterAllCallback) {
                    ((AfterAllCallback) extension).afterAll(context);
                }
            }
            assertThat(Bukkit.getServer()).as("the fixture must not poison the next config test").isSameAs(previous);
        } finally {
            server.set(null, outer);
        }
    }

    @Test
    void callbackRestoresNullAndBorrowedServersAndMayBeRepeated() throws Exception {
        Field server = Bukkit.class.getDeclaredField("server");
        server.setAccessible(true);
        Server outer = Bukkit.getServer();
        try {
            for (Server previous : new Server[] {null, mock(Server.class)}) {
                server.set(null, previous);
                MockBukkitHelper.ServerStateExtension extension = new MockBukkitHelper.ServerStateExtension();
                ExtensionContext context = context();
                extension.beforeAll(context);
                server.set(null, mock(Server.class));
                extension.afterAll(context);
                assertThat(Bukkit.getServer()).as("restore the owner's exact entry state").isSameAs(previous);
                extension.afterAll(context);
                assertThat(Bukkit.getServer()).as("a repeated callback does not clear a borrowed server").isSameAs(previous);
            }
        } finally {
            server.set(null, outer);
        }
    }

    @Test
    void everyBareServerOwnerRegistersTheRestoringLifecycle() throws Exception {
        assertFixtureOwnersRestoreState(MockBukkitHelper.ServerStateExtension.class, SERVER_INSTALL);
    }

    @Test
    void everyMockUltiToolsOwnerRegistersTheRestoringLifecycle() throws Exception {
        assertFixtureOwnersRestoreState(TestHelper.UltiToolsStateExtension.class, SINGLETON_INSTALL);
    }

    @ParameterizedTest
    @CsvSource({
            "api/ExternalPluginIntegrationTest.java, server",
            "api/ExternalPluginIntegrationTest.java, ultiTools",
            "websocket/PanelResponderRegistryTest.java, server",
            "bootstrap/RealFrameworkTestBootTest.java, ultiTools"
    })
    void reflectiveFixtureWritesAreFoundInExistingTestSources(String source, String fieldName) {
        Path owner = Paths.get("src/test/java/com/ultikits/ultitools", source);
        Pattern installation = fieldName.equals("server") ? SERVER_INSTALL : SINGLETON_INSTALL;
        assertThat(installsFixture(owner, installation)).as("find %s writes in %s", fieldName, source).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"Bukkit, server", "UltiTools, ultiTools"})
    void fieldHelperWritesAreDistinguishedFromReads(String owner, String fieldName) {
        Pattern installation = fieldName.equals("server") ? SERVER_INSTALL : SINGLETON_INSTALL;
        String lookup = "field ( " + owner + " . class, \"" + fieldName + "\" )";
        assertThat(installation.matcher(lookup + " .set(null, value)").find()).isTrue();
        assertThat(installation.matcher(lookup + " .get(null)").find()).isFalse();
        assertThat(installation.matcher("Field saved = " + lookup + "; saved.get(null);").find()).isFalse();
        assertThat(installation.matcher("Field saved = " + lookup + "; unrelated.set(null, value);").find())
                .isFalse();
    }

    @Test
    void singletonCallbackRestoresNullAndBorrowedInstancesAndMayBeRepeated() throws Exception {
        Field instance = UltiTools.class.getDeclaredField("ultiTools");
        instance.setAccessible(true);
        Object outer = instance.get(null);
        try {
            for (UltiTools previous : new UltiTools[] {null, mock(UltiTools.class)}) {
                instance.set(null, previous);
                var extension = new TestHelper.UltiToolsStateExtension();
                ExtensionContext context = context();
                extension.beforeAll(context);
                instance.set(null, mock(UltiTools.class));
                extension.afterAll(context);
                assertThat(instance.get(null)).as("restore the exact singleton at entry").isSameAs(previous);
                extension.afterAll(context);
                assertThat(instance.get(null)).as("a repeated callback leaves the singleton alone").isSameAs(previous);
            }
        } finally {
            instance.set(null, outer);
        }
    }

    private static void assertFixtureOwnersRestoreState(Class<? extends Extension> restorer, Pattern installation)
            throws Exception {
        Path sources = Paths.get("src/test/java");
        List<Path> owners;
        try (Stream<Path> files = Files.walk(sources)) {
            owners = files.filter(path -> path.toString().endsWith(".java"))
                    .filter(path -> !path.getFileName().toString().equals("TestHelper.java"))
                    .filter(path -> !path.getFileName().toString().equals("V2StubSession.java"))
                    .filter(path -> !path.getFileName().toString().equals("BukkitServerIsolationTest.java"))
                    .filter(path -> installsFixture(path, installation)).collect(Collectors.toList());
        }
        assertThat(owners).as("positive control: this scan found tests that install the fixture").isNotEmpty();
        List<String> missing = new ArrayList<>();
        for (Path source : owners) {
            String className = sources.relativize(source).toString().replace(java.io.File.separatorChar, '.')
                    .replaceFirst("\\.java$", "");
            Class<?> owner = loadTestClass(className);
            boolean annotated = Arrays.stream(owner.getAnnotationsByType(ExtendWith.class))
                    .flatMap(annotation -> Arrays.stream(annotation.value())).anyMatch(restorer::equals);
            if (!annotated && registeredExtensions(owner).stream().noneMatch(restorer::isInstance)) {
                missing.add(className);
            }
        }
        assertThat(missing).as("test classes missing %s", restorer.getSimpleName()).isEmpty();
    }

    /**
     * Resolves a test class by name. Both call sites pass names taken from this repository's own test
     * sources — a fixed literal list and a directory scan — so no external input reaches the call.
     */
    private static Class<?> loadTestClass(String className) throws ClassNotFoundException {
        // nosemgrep: java.lang.security.audit.unsafe-reflection.unsafe-reflection
        return Class.forName(className, false, BukkitServerIsolationTest.class.getClassLoader());
    }

    private static boolean installsFixture(Path source, Pattern installation) {
        try {
            String text = Files.readString(source, StandardCharsets.UTF_8);
            return installation.matcher(text).find();
        } catch (java.io.IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        }
    }

    private static List<Extension> extensions(Class<?> owner) throws Exception {
        List<Extension> extensions = new ArrayList<>();
        for (ExtendWith annotation : owner.getAnnotationsByType(ExtendWith.class)) {
            for (Class<? extends Extension> type : annotation.value()) {
                extensions.add(type.getDeclaredConstructor().newInstance());
            }
        }
        extensions.addAll(registeredExtensions(owner));
        return extensions;
    }

    private static List<Extension> registeredExtensions(Class<?> owner) throws IllegalAccessException {
        List<Extension> extensions = new ArrayList<>();
        for (Class<?> type = owner; type != null; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (field.isAnnotationPresent(RegisterExtension.class)
                        && Modifier.isStatic(field.getModifiers()) && !Modifier.isPrivate(field.getModifiers())) {
                    field.setAccessible(true);
                    if (field.get(null) instanceof Extension extension) {
                        extensions.add(extension);
                    }
                }
            }
        }
        return extensions;
    }

    private static void lifecycle(Class<?> owner, Class<? extends Annotation> annotation) throws Exception {
        for (Method method : owner.getDeclaredMethods()) {
            if (method.isAnnotationPresent(annotation)) {
                method.setAccessible(true);
                method.invoke(null);
            }
        }
    }

    private static ExtensionContext context() {
        ExtensionContext context = mock(ExtensionContext.class);
        ExtensionContext.Store store = mock(ExtensionContext.Store.class);
        Map<Object, Object> values = new HashMap<>();
        when(context.getStore(any())).thenReturn(store);
        doAnswer(call -> { values.put(call.getArgument(0), call.getArgument(1)); return null; })
                .when(store).put(any(), any());
        when(store.remove(any(), any()))
                .thenAnswer(call -> values.remove(call.getArgument(0)));
        return context;
    }
}
