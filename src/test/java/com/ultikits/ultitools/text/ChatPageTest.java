package com.ultikits.ultitools.text;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;

import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.commands.CoreCommandKeys;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ComponentIteratorType;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

class ChatPageTest {
    private static final List<Integer> TWELVE = IntStream.rangeClosed(1, 12).boxed().toList();

    @Test
    void selectsTheEntriesAndTheirPositionInTheWholeList() {
        ChatPage<Integer> middle = ChatPage.of(TWELVE, 5, 2);
        assertThat(middle.entries()).containsExactly(6, 7, 8, 9, 10);
        assertThat(middle.first()).isEqualTo(6);
        assertThat(middle.number()).isEqualTo(2);
        assertThat(middle.pages()).isEqualTo(3);
        assertThat(ChatPage.of(TWELVE, 5, 3).entries()).containsExactly(11, 12);
        assertThat(ChatPage.of(TWELVE, 6, 2).pages()).as("a full last page adds no empty one").isEqualTo(2);
    }

    @Test
    void aNumberOutsideTheListSelectsTheNearestPage() {
        assertThat(ChatPage.of(TWELVE, 5, Integer.MIN_VALUE).number()).isEqualTo(1);
        assertThat(ChatPage.of(TWELVE, 5, Integer.MAX_VALUE).entries()).containsExactly(11, 12);
        assertThat(ChatPage.of(TWELVE, Integer.MAX_VALUE, 1).entries()).isEqualTo(TWELVE);
    }

    @Test
    void anEmptyListHasOnePageWithoutArrows() {
        ChatPage<String> page = ChatPage.of(List.of(), 5, 4);
        assertThat(page.entries()).isEmpty();
        assertThat(page.pages()).isEqualTo(1);
        assertThat(plain(page.turner(number -> "/mail list " + number))).isEqualTo("1/1");
    }

    @Test
    void laterChangesToTheListDoNotReachThePage() {
        List<String> source = new ArrayList<>(List.of("a", "b"));
        ChatPage<String> page = ChatPage.of(source, 5, 1);
        source.clear();
        assertThat(page.entries()).containsExactly("a", "b");
    }

    @Test
    void theArrowsRunTheCommandOfTheNeighbouringPages() {
        Component middle = ChatPage.of(TWELVE, 5, 2).turner(number -> "/mail list " + number);
        assertThat(plain(middle)).isEqualTo("\u00AB 2/3 \u00BB");
        assertThat(middle.children()).extracting(Component::clickEvent).containsExactly(
                ClickEvent.runCommand("/mail list 1"), null, ClickEvent.runCommand("/mail list 3"));
        assertThat(plain(ChatPage.of(TWELVE, 5, 1).turner(number -> "/x " + number))).isEqualTo("1/3 \u00BB");
        assertThat(plain(ChatPage.of(TWELVE, 5, 3).turner(number -> "/x " + number))).isEqualTo("\u00AB 3/3");
    }

    @Test
    void theArrowsStayClickableInsideATranslatedMessage() {
        Component pages = ChatPage.of(TWELVE, 5, 1).turner(number -> "/mail list " + number);
        try (var catalogue = new CommandMessageTestSupport("en")) {
            Component line = catalogue.messages().render(CoreCommandKeys.UL_RELOAD_DONE, Locale.ENGLISH, Arg.component("module", pages));
            assertThat(plain(line)).isEqualTo("Module 1/3 \u00BB has been reloaded");
            assertThat(line.iterable(ComponentIteratorType.DEPTH_FIRST)).extracting(Component::clickEvent)
                    .contains(ClickEvent.runCommand("/mail list 2"));
        }
    }

    @Test
    void refusesAPageThatHoldsNothing() {
        assertThatThrownBy(() -> ChatPage.of(TWELVE, 0, 1)).isInstanceOf(IllegalArgumentException.class);
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }
}
