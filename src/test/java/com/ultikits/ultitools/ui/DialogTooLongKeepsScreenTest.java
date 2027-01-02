package com.ultikits.ultitools.ui;

import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.dialog.DialogBackend;
import com.ultikits.ultitools.ui.dialog.DialogModel;
import com.ultikits.ultitools.ui.dialog.DialogPresenter;
import com.ultikits.ultitools.ui.dialog.DialogTicket;
import com.ultikits.ultitools.ui.layout.FormPage;
import com.ultikits.ultitools.ui.layout.Node;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.logging.Logger;
import java.util.stream.Stream;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.argumentSet;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A dialog that can never be shown must not end the chest screen in front of the player, or its container. */
class DialogTooLongKeepsScreenTest {
    private static final Text TITLE = Text.plain("Title");
    private static final int LIMIT = 21_845;

    private final Messages messages = mock(Messages.class);
    private final UiBackend chest = mock(UiBackend.class);
    private final List<DialogModel> shown = new ArrayList<>();
    private FrameworkRuntimeFixture fixture;
    private UiService ui;
    private PlayerMock player;
    private SlotContainer box;
    private GridSession grid;

    @BeforeEach void setUp() {
        player = MockBukkit.mock().addPlayer("Viewer");
        fixture = new FrameworkRuntimeFixture();
        ui = fixture.service("Shop");
        when(messages.render(any(Text.class), any(Audience.class))).thenAnswer(call ->
                call.getArgument(0) instanceof Text.Literal literal ? literal.component() : Component.text("Action"));
        when(chest.id()).thenReturn(Key.key("test", "chest"));
        when(chest.supports(any(Grid.class), any())).thenReturn(true);
        fixture.register(chest);
        fixture.register(new DialogBackend(messages, new DialogPresenter() {
            @Override public void show(Player viewer, DialogModel model, DialogTicket ticket) { shown.add(model); }
            @Override public void dismiss(Player viewer) { /* No client in this test. */ }
        }, mock(Logger.class), ignored -> "Shop"));
        box = ui.container(ContainerSpec.storage(1).disposition(Disposition.COMMIT)
                .store(ignored -> java.util.concurrent.CompletableFuture.completedFuture(new StoreAnswer.Written()))
                .undelivered((ignored, ignored2) -> { }).baseline(List.of(new ItemStack(Material.DIAMOND))).build());
        grid = ui.show(player, Grid.builder(TITLE, 1)
                .bind(GridSlot.ofIndex(0), box, 0, BindingMode.EDITABLE).build());
        fixture.advanceTicks(2);
    }

    @AfterEach void tearDown() {
        try { fixture.close(); } finally { MockBukkit.unmock(); }
    }

    private static Text text(int length) { return Text.literal(Component.text("汉".repeat(length))); }

    private static Form form(Text label) {
        return Form.builder(TITLE).input(TextInput.builder("name", label).build()).build();
    }

    // A prefilled multiline form is handled by the page session instead of the ordinary one.
    private static UiIntent<?> multiline(int length) {
        return Form.builder(TITLE).input(TextInput.builder("name", text(length)).maxLines(2)
                .initial("prefilled").build()).build();
    }

    static Stream<Arguments> dialogs() {
        return Stream.<java.util.Map.Entry<String, Function<Integer, UiIntent<?>>>>of(
                java.util.Map.entry("notice body", n -> Notice.builder(TITLE).addBody(text(n)).build()),
                java.util.Map.entry("confirm title", n -> Confirm.builder(text(n)).build()),
                java.util.Map.entry("mapped confirm", n -> Confirm.builder(text(n)).build().mapAnswer(yes -> yes)),
                java.util.Map.entry("choice option", n -> Choice.<Integer>builder(TITLE).option(1, text(n)).build()),
                java.util.Map.entry("form label", n -> form(text(n))),
                java.util.Map.entry("multiline form", DialogTooLongKeepsScreenTest::multiline),
                java.util.Map.entry("layout", n -> Layout.<Integer>builder(TITLE).root(Node.text(text(n))).build()),
                java.util.Map.entry("layout with an alternative", n -> Layout.<Ack>builder(TITLE).root(Node.text(TITLE))
                        .fallback(Notice.builder(text(n)).build()).build()),
                java.util.Map.entry("form page", n -> FormPage.of(form(text(n)), Function.identity()).build()))
                .map(entry -> argumentSet(entry.getKey(), entry.getValue()));
    }

    private void assertUntouched() {
        assertThat(grid.isOpen()).isTrue();
        assertThat(box.state()).isEqualTo(ContainerState.EDITABLE);
        verify(chest, never()).close(any());
        assertThat(shown).isEmpty();
    }

    @ParameterizedTest @MethodSource("dialogs")
    void refusedTextLeavesTheChestAndItsContainer(Function<Integer, UiIntent<?>> dialog) {
        var session = ui.show(player, dialog.apply(LIMIT + 1));
        fixture.advanceTicks(2);
        assertThat(session.result().toCompletableFuture().getNow(null))
                .isEqualTo(new UiResult.Closed<>(CloseReason.UNSUPPORTED));
        assertUntouched();
    }

    @ParameterizedTest @MethodSource("dialogs")
    void longestAcceptedTextStillReplacesTheChest(Function<Integer, UiIntent<?>> dialog) {
        var session = ui.show(player, dialog.apply(LIMIT));
        fixture.advanceTicks(2);
        assertThat(session.isOpen()).isTrue();
        assertThat(shown).hasSize(1);
        assertThat(grid.result().toCompletableFuture().getNow(null))
                .isEqualTo(new UiResult.Closed<>(CloseReason.REPLACED));
        assertThat(box.state()).isEqualTo(ContainerState.ENDED);
    }

    @Test void refusedFirstPageLeavesTheChestAndItsContainer() {
        var session = UiPage.of(1).view(ignored -> Notice.builder(text(LIMIT + 1)).build())
                .on((ignored, ignored2) -> UiPage.end()).show(ui, player);
        fixture.advanceTicks(2);
        assertThat(session.result().toCompletableFuture().getNow(null))
                .isEqualTo(new UiResult.Closed<>(CloseReason.INTERRUPTED));
        assertUntouched();
    }

    @Test void refusedQuestionNeverHidesItsGrid() {
        var question = grid.ask(Notice.builder(text(LIMIT + 1)).build());
        fixture.advanceTicks(2);
        assertThat(question.result().toCompletableFuture().getNow(null))
                .isEqualTo(new UiResult.Closed<>(CloseReason.UNSUPPORTED));
        assertUntouched();
    }

    @Test void failedTextLeavesTheChestAndItsContainer() {
        var broken = Text.plain("broken");
        when(messages.render(broken, (Audience) player)).thenThrow(new IllegalStateException("catalogue"));
        var session = ui.show(player, Notice.builder(broken).build());
        fixture.advanceTicks(2);
        assertThat(session.result().toCompletableFuture().getNow(null))
                .isEqualTo(new UiResult.Closed<>(CloseReason.UNSUPPORTED));
        assertUntouched();
    }

    @ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void eachTextIsRenderedOnce(boolean page) {
        var body = Text.plain("body");
        var notice = Notice.builder(TITLE).addBody(body).build();
        if (page) UiPage.of(1).view(ignored -> notice).on((ignored, ignored2) -> UiPage.end()).show(ui, player);
        else ui.show(player, notice);
        fixture.advanceTicks(2);
        assertThat(shown).hasSize(1);
        verify(messages, times(1)).render(body, (Audience) player);
    }
}
