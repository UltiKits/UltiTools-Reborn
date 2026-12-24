package com.ultikits.ultitools.testkit.doubles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.ultikits.ultitools.text.Messages;

import fixture.doubles.Greeter;
import fixture.inprocess.FixtureModule;
import net.kyori.adventure.text.Component;

/** The message contract on files read without a framework, and how the files are found. */
class TestMessagesTest extends AbstractMessagesContract {
    private final TestMessages texts = TestMessages.of(FixtureModule.class);

    @Override
    Messages messages() {
        return texts.messages();
    }

    @AfterEach
    void close() {
        texts.close();
    }

    @Test
    void fallsBackToTheGivenLanguageAndThenToTheDeclaredSourceLanguage(@TempDir Path classes) throws Exception {
        String name = Greeter.class.getName();
        Path compiled = classes.resolve(name.replace('.', '/') + ".class");
        Files.createDirectories(compiled.getParent());
        try (var source = Greeter.class.getResourceAsStream("Greeter.class")) {
            Files.copy(source, compiled);
        }
        Files.writeString(classes.resolve("plugin.yml"), "name: Greeter\nmain: " + name + "\nsource-language: de\n");
        Files.createDirectory(classes.resolve("messages"));
        Files.writeString(classes.resolve("messages/de.yml"), "open: Offen\nonly-german: Nur hier\n");
        Files.writeString(classes.resolve("messages/en.yml"), "open: Open\n");

        try (var loader = new URLClassLoader(new URL[] {classes.toUri().toURL()}, null)) {
            var main = loader.loadClass(name);
            try (var german = TestMessages.of(main, Locale.GERMAN); var english = TestMessages.of(main, Locale.ENGLISH)) {
                assertThat(inJapanese(german, "open")).isEqualTo(Component.text("Offen"));
                assertThat(inJapanese(english, "open")).isEqualTo(Component.text("Open"));
                assertThat(inJapanese(english, "only-german")).isEqualTo(Component.text("Nur hier"));
            }
        }
    }

    private static Component inJapanese(TestMessages project, String path) {
        return project.messages().render(project.messages().key(path), Locale.JAPANESE);
    }

    @Test
    void explainsWhyNothingCouldBeLoaded() throws Exception {
        assertThatIllegalArgumentException().isThrownBy(() -> TestMessages.of(TestMessagesTest.class))
                .withMessageContaining("declares " + TestMessagesTest.class.getName() + " as its main class");
        assertThatIllegalArgumentException().isThrownBy(() -> TestMessages.of(Test.class))
                .withMessageContaining("not in a compiled class directory");
        // This fixture module is compiled to its own directory, which has a plugin.yml and no messages.
        var withoutMessages = Class.forName("fixture.splitlayout.SplitLayoutModule");
        assertThatIllegalArgumentException().isThrownBy(() -> TestMessages.of(withoutMessages))
                .withMessageContaining("No messages/<locale>.yml in");
    }

    @Test
    void writesNoFilesNextToTheClasses() throws Exception {
        Path folder = Path.of(FixtureModule.class.getResource("/messages/en.yml").toURI()).getParent();
        try (var files = Files.list(folder)) {
            assertThat(files.map(path -> path.getFileName().toString())).containsExactly("en.yml");
        }
    }
}
