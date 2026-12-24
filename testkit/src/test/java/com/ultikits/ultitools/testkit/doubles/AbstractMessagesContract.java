package com.ultikits.ultitools.testkit.doubles;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;

import org.junit.jupiter.api.Test;

import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/** Holds for messages read by the test kit and for those a running framework injects. */
abstract class AbstractMessagesContract {
    abstract Messages messages();

    String namespace() {
        return "inprocessfixture";
    }

    @Test
    void usesTheProjectsNamespaceAndFiles() {
        assertThat(messages().namespace()).isEqualTo(namespace());
        assertThat(messages().render(messages().key("greet.hello"), Locale.ENGLISH, Arg.string("player", "<b>Mia")))
                .isEqualTo(Component.text("Hello, <b>Mia!", NamedTextColor.GREEN));
        assertThat(messages().isDefined(messages().key("greet.hello"), Locale.ENGLISH)).isTrue();
        assertThat(messages().isDefined(messages().key("greet.hello"), Locale.CHINESE)).isFalse();
    }

    @Test
    void fallsBackToTheSourceLanguageAndThenToTheKey() {
        assertThat(messages().render(messages().text("greet.external"), Locale.CHINESE))
                .isEqualTo(Component.text("Hello from the external plugin!"));
        assertThat(messages().render(Text.of(messages().key("greet.absent")), Locale.ENGLISH))
                .isEqualTo(Component.text(namespace() + ":greet.absent"));
    }
}
