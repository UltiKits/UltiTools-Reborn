package com.ultikits.ultitools.testkit.doubles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.ultikits.ultitools.text.Messages;

import fixture.external.ExternalFixturePlugin;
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
    void readsAnExternalPluginsPaperDescriptor() {
        try (var external = TestMessages.of(ExternalFixturePlugin.class, Locale.CHINESE)) {
            assertThat(external.messages().namespace()).isEqualTo("kitexternalfixture");
            assertThat(external.messages().render(external.messages().text("greet.external"), Locale.CHINESE))
                    .isEqualTo(Component.text("Hello from the external plugin!"));
        }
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
