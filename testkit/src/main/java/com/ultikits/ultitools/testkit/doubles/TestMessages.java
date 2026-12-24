package com.ultikits.ultitools.testkit.doubles;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;
import java.util.logging.Logger;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.internal.ConfiguredLocaleResolver;
import com.ultikits.ultitools.text.internal.TextEngine;
import com.ultikits.ultitools.utils.CodeSourceLocations;
import com.ultikits.ultitools.utils.DirectoryModuleDescriptor;

/**
 * Experimental {@link Messages} for unit tests, reading the project's real
 * {@code messages/<locale>.yml} files without starting UltiTools:
 * <pre>{@code
 * try (var texts = TestMessages.of(MyModule.class)) {
 *     var service = new GreetingService(texts.messages());
 *     ...
 * }
 * }</pre>
 * Module authors pass their module class, external plugin developers their {@code JavaPlugin} class.
 * Rendering, locale fallback and missing-key warnings are the framework's own. Files that a server
 * owner would edit are not read, and UltiTools' own messages are not loaded: a key in the
 * {@code ultitools} namespace renders as the key.
 *
 * @since 7.10.0
 */
@ApiStatus.Experimental
public final class TestMessages implements AutoCloseable {
    private final TextEngine engine;
    private final Messages messages;

    private TestMessages(Class<?> mainClass, Locale fallback) throws IOException {
        Path classes = CodeSourceLocations.directoryOf(mainClass);
        if (classes == null) {
            throw new IllegalArgumentException(mainClass.getName() + " is not in a compiled class directory. "
                    + "TestMessages reads the messages of the project under test, not of a dependency JAR.");
        }
        YamlConfiguration descriptor = descriptor(mainClass, classes);
        String name = Objects.requireNonNull(descriptor.getString("name"), "The plugin descriptor has no name");
        var logger = Logger.getLogger(TestMessages.class.getName());
        engine = new TextEngine(new ConfiguredLocaleResolver(() -> "auto", fallback::toLanguageTag, logger), logger);
        try {
            String namespace = MessageKey.namespaceFor(name);
            // No server owner has edited anything: point the overrides at a folder that does not exist.
            var location = classes.toUri().toURL();
            var overrides = classes.resolve("messages", "no-overrides-in-tests");
            var prepared = Plugin.class.isAssignableFrom(mainClass)
                    ? engine.prepareExternal(name, location, overrides)
                    : engine.prepare(namespace, name, location, overrides, descriptor.getString("source-language"));
            if (prepared == null || prepared.loaded().shippedFiles().isEmpty()) {
                throw new IllegalArgumentException("No messages/<locale>.yml in " + classes
                        + ". TestMessages looks where the classes are, as UltiTools does for a class directory.");
            }
            engine.publish(prepared, this);
            messages = engine.messagesFor(namespace);
        } catch (IOException | RuntimeException failure) {
            engine.close();
            throw failure;
        }
    }

    /**
     * Loads the message files, with English as the server's fallback language.
     *
     * @param mainClass the {@code main} class named in the project's {@code plugin.yml} or {@code paper-plugin.yml}
     * @return the loaded messages
     */
    public static TestMessages of(Class<?> mainClass) {
        return of(mainClass, Locale.ENGLISH);
    }

    /**
     * Loads the message files.
     *
     * @param mainClass the {@code main} class named in the project's {@code plugin.yml} or {@code paper-plugin.yml}
     * @param fallback  the server's fallback language, also used for the console
     * @return the loaded messages
     */
    public static TestMessages of(Class<?> mainClass, Locale fallback) {
        try {
            return new TestMessages(mainClass, fallback);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not read the message files of " + mainClass.getName(), failure);
        }
    }

    private static YamlConfiguration descriptor(Class<?> mainClass, Path classes) throws IOException {
        for (Path file : Arrays.asList(classes.resolve("paper-plugin.yml"), DirectoryModuleDescriptor.find(mainClass, classes))) {
            if (file != null && Files.isRegularFile(file)) {
                var descriptor = YamlConfiguration.loadConfiguration(file.toFile());
                if (mainClass.getName().equals(descriptor.getString("main"))) {
                    return descriptor;
                }
            }
        }
        throw new IllegalArgumentException("No plugin.yml or paper-plugin.yml for " + classes + " declares "
                + mainClass.getName() + " as its main class.");
    }

    /**
     * Returns the messages, bound to the project's namespace. Players see their own language.
     *
     * @return the instance to pass to the code under test
     */
    public Messages messages() {
        return messages;
    }

    /** Releases the loaded files. Keys render as themselves afterwards. */
    @Override
    public void close() {
        engine.close();
    }
}
