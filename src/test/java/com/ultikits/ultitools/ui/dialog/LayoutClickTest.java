package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.compat.NeedsSprites;
import com.ultikits.ultitools.text.*;
import com.ultikits.ultitools.text.internal.ConfiguredLocaleResolver;
import com.ultikits.ultitools.text.internal.TextEngine;
import com.ultikits.ultitools.ui.*;
import com.ultikits.ultitools.ui.dialog.layout.LayoutHits;
import com.ultikits.ultitools.ui.dialog.panel.PanelDelivery;
import com.ultikits.ultitools.ui.layout.Accordion;
import com.ultikits.ultitools.ui.layout.Alert;
import com.ultikits.ultitools.ui.layout.Controls;
import com.ultikits.ultitools.ui.layout.EmptyState;
import com.ultikits.ultitools.ui.layout.GroupItem;
import com.ultikits.ultitools.ui.layout.TestNodes;
import com.ultikits.ultitools.ui.layout.Node;
import com.ultikits.ultitools.ui.layout.FormPage;
import com.ultikits.ultitools.ui.layout.FormPart;
import com.ultikits.ultitools.ui.layout.LayoutPart;
import com.ultikits.ultitools.ui.layout.Spinner;
import com.ultikits.ultitools.ui.layout.Shape;
import com.ultikits.ultitools.ui.layout.Skeleton;
import com.ultikits.ultitools.ui.dialog.panel.PanelMotion;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import io.papermc.paper.connection.PlayerGameConnection;
import com.ultikits.ultitools.ui.layout.Theme;
import com.ultikits.ultitools.ui.dialog.panel.PanelLayout;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.DyedItemColor;
import io.papermc.paper.datacomponent.item.UseCooldown;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.*;
import io.papermc.paper.registry.data.dialog.body.ItemDialogBody;
import io.papermc.paper.registry.data.dialog.type.MultiActionType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.Material;
import org.bukkit.Color;
import org.mockbukkit.mockbukkit.MockBukkit;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.logging.Logger;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class LayoutClickTest {
    private final Player viewer = mock(Player.class);
    private final PlayerGameConnection connection = mock(PlayerGameConnection.class);
    private final UiSession<?> session = mock(UiSession.class);
    private final DialogPresenter.Capture capture = mock(DialogPresenter.Capture.class);
    private final Queue<Integer> answers = new ConcurrentLinkedQueue<>();
    private final UiBackend.BackendCallbacks<?> callbacks = mock(UiBackend.BackendCallbacks.class);
    private final AtomicReference<Runnable> exit = new AtomicReference<>(() -> answers.add(-1));
    private final Text title = Text.plain("Page");
    private long now;
    private DialogBackend backend;

    @BeforeEach void setup() {
        var messages = mock(Messages.class);
        when(messages.render(any(Text.class),any(Audience.class))).thenReturn(Component.text("Read"));
        // Keep the accordion markers on one line in their eight-pixel column.
        for (String marker : List.of("+", "-"))
            when(messages.render(eq(Text.plain(marker)), any(Audience.class))).thenReturn(Component.text(marker));
        when(viewer.getUniqueId()).thenReturn(UUID.randomUUID());
        when(viewer.locale()).thenReturn(Locale.US);
        when(viewer.getConnection()).thenReturn(connection);
        when(connection.getPlayer()).thenReturn(viewer);
        when(session.viewer()).thenReturn(viewer);
        when(session.isOpen()).thenReturn(true);
        backend = ClockedDialogs.create(messages,capture,mock(Logger.class),"Test",() -> now);
    }

    private String show(String key, int x, int value) {
        var target = Node.target(title, value, Node.<Integer>space(32,12)).key(key);
        return show(session, Node.row(0,Node.space(x,0),target)).hits().tokens().get(0);
    }

    private DialogBackend.Prepared<Integer> show(UiSession<?> session, Node<Integer> root) {
        var page = Layout.<Integer>builder(title).root(root).build();
        var frame = backend.prepare(session,page,UiPage.Labels.DEFAULT);
        backend.layout(session,frame,exit,answers::add,callbacks);
        when(session.wasShown()).thenReturn(true);
        return frame;
    }

    private PlayerCustomClickEvent packet(String token) {
        var event = mock(PlayerCustomClickEvent.class);
        var response = mock(DialogResponseView.class);
        when(event.getIdentifier()).thenReturn(LayoutHits.KEY);
        when(event.getCommonConnection()).thenReturn(connection);
        when(event.getDialogResponseView()).thenReturn(response);
        when(response.getText("u")).thenReturn(token);
        return event;
    }

    @Test void nativeSubmitKeepsInputsAndRejectsStaleForeignAndForgedTokens() {
        var note = TextInput.builder("note", title).build();
        var form = Form.builder(title).input(note).build();
        var received = new ArrayList<String>();
        var tokens = new ArrayList<String>();
        doAnswer(call -> {
            DialogTicket ticket = call.getArgument(2);
            tokens.add(ticket.token(new ButtonRole.Submit()));
            return null;
        }).when(capture).present(eq(viewer), any(), any(), eq(form));
        for (int i = 0; i < 2; i++)
            backend.page(session, form, exit, values -> received.add(values.get(note)), callbacks, null);
        assertThat(tokens).hasSize(2).doesNotHaveDuplicates();
        String current = tokens.getLast();
        backend.click(packet(tokens.getFirst()));
        backend.click(packet(current + ".1"));
        var other = mock(PlayerGameConnection.class);
        when(other.getPlayer()).thenReturn(viewer);
        var foreign = packet(current);
        when(foreign.getCommonConnection()).thenReturn(other);
        backend.click(foreign);
        assertThat(received).isEmpty();
        verify(callbacks, never()).closed(any());
        var ok = packet(current);
        when(ok.getDialogResponseView().getText("i0")).thenReturn("draft");
        backend.click(ok);
        backend.click(ok);
        assertThat(received).containsExactly("draft");
    }

    @Test void singleChoiceSpendsOnlyTheOwnersCurrentToken() {
        UiSession<Integer> single = mock(UiSession.class);
        UiBackend.BackendCallbacks<Integer> result = mock(UiBackend.BackendCallbacks.class);
        when(single.viewer()).thenReturn(viewer);
        when(single.isOpen()).thenReturn(true);
        when(viewer.isOnline()).thenReturn(true);
        when(viewer.getOpenInventory()).thenReturn(mock(org.bukkit.inventory.InventoryView.class));
        var choice = Choice.<Integer>builder(title).option(42, title).build();
        when(single.intent()).thenReturn(choice);
        var pick = new AtomicReference<String>();
        doAnswer(call -> {
            DialogTicket ticket = call.getArgument(2);
            pick.set(ticket.token(new ButtonRole.Pick(0)));
            return null;
        }).when(capture).present(eq(viewer), any(), any(), eq(choice));
        backend.open(single, result);
        var foreign = mock(Player.class);
        when(foreign.getUniqueId()).thenReturn(UUID.randomUUID());
        when(connection.getPlayer()).thenReturn(foreign);
        backend.click(packet(pick.get()));
        verify(result, never()).completed(any());
        when(connection.getPlayer()).thenReturn(viewer);
        backend.click(packet(pick.get()));
        backend.click(packet(pick.get()));
        verify(result).completed(42);
        assertThat(pick.get()).startsWith("b.").hasSize(24);
    }

    @Test void windowsUseOneFixedKeyAndSpendTheAnswerOnce() {
        assertThat(windowAnswers(Choice.<Integer>builder(title).option(42, title).build())).containsExactly(42);
        assertThat(windowAnswers(Confirm.builder(title).build())).containsExactly(true);
        assertThat(windowAnswers(Confirm.builder(title).yesTone(Tone.DANGER).build())).containsExactly(false);
        assertThat(windowAnswers(Notice.builder(title).build())).containsExactly(Ack.ACK);
    }

    private <R> List<R> windowAnswers(UiIntent<R> intent) {
        UiSession<R> single = mock(UiSession.class);
        UiBackend.BackendCallbacks<R> result = mock(UiBackend.BackendCallbacks.class);
        when(single.viewer()).thenReturn(viewer);
        when(single.isOpen()).thenReturn(true);
        when(single.intent()).thenReturn(intent);
        when(viewer.isOnline()).thenReturn(true);
        when(viewer.getOpenInventory()).thenReturn(mock(org.bukkit.inventory.InventoryView.class));
        List<R> received = new ArrayList<>();
        doAnswer(call -> received.add(call.getArgument(0))).when(result).completed(any());
        List<String> tokens = new ArrayList<>();
        doAnswer(call -> {
            captureWindowButtons(call.getArgument(1), call.getArgument(2), tokens);
            return null;
        }).when(capture).present(eq(viewer), any(), any(), eq(intent));
        backend.open(single, result);
        assertThat(tokens).isNotEmpty().doesNotHaveDuplicates();
        var wrong = packet(tokens.getFirst());
        when(wrong.getIdentifier()).thenReturn(Key.key("other:layout"));
        backend.click(wrong);
        assertThat(received).isEmpty();
        backend.click(packet(tokens.getFirst()));
        for (String token : tokens) backend.click(packet(token));
        verify(result, never()).closed(any());
        verify(result, never()).interrupted(any());
        return received;
    }

    private void captureWindowButtons(DialogModel model, DialogTicket ticket, List<String> tokens) {
        var provider = mock(DialogInstancesProvider.class);
        when(provider.dialogBaseBuilder(any())).thenReturn(mock(DialogBase.Builder.class, RETURNS_SELF));
        when(provider.actionButtonBuilder(any())).thenReturn(mock(ActionButton.Builder.class, RETURNS_SELF));
        when(provider.multiAction(anyList())).thenReturn(mock(MultiActionType.Builder.class, RETURNS_SELF));
        when(provider.customClick(any(), any())).thenAnswer(call -> {
            assertThat(call.<Key>getArgument(0)).isEqualTo(LayoutHits.KEY);
            String data = call.<net.kyori.adventure.nbt.api.BinaryTagHolder>getArgument(1).string();
            String token = data.substring(4, data.length() - 2);
            assertThat(token).startsWith("b.").hasSize(24);
            assertThat(data).isEqualTo(LayoutHits.payload(token).string());
            tokens.add(token);
            return null;
        });
        try (var factory = mockStatic(DialogInstancesProvider.class);
             var dialogs = mockStatic(Dialog.class)) {
            factory.when(DialogInstancesProvider::instance).thenReturn(provider);
            dialogs.when(() -> Dialog.create(any())).thenReturn(mock(Dialog.class));
            new PaperDialogPresenter().show(viewer, model, ticket);
        }
        assertThat(tokens).hasSize(model.buttons().size() + (model.exit() == null ? 0 : 1));
        verify(provider, never()).register(any(), any());
    }

    @Test void nativeFormControlRetainsInputAndStopsWhenPending() {
        var note = TextInput.builder("note", title).build();
        var form = Form.builder(title).input(note).build();
        var layout = FormPage.of(form, values -> 0)
                .below("buy", Controls.button(title, 7)).build();
        var frame = backend.prepare(session, layout, UiPage.Labels.DEFAULT);
        var buy = new AtomicReference<String>();
        var retained = new ArrayList<String>();
        doAnswer(call -> {
            DialogTicket ticket = call.getArgument(2);
            buy.set(ticket.token(frame.model().buttons().get(1).role()));
            return null;
        }).when(capture).presentLayout(eq(viewer), any(), any(), any(), any(), any());
        backend.layout(session, frame, exit, answers::add, callbacks,
                values -> fail("Unexpected submit"), (button, values) -> {
                    retained.add(values.get(note));
                    answers.add(frame.controls().get(button.index()));
                });
        for (String invalid : List.of("0", "2", "x", "1".repeat(20))) {
            var bad = packet(buy.get());
            when(bad.getDialogResponseView().getText("v")).thenReturn(invalid);
            backend.click(bad);
        }
        assertThat(answers).isEmpty();
        var event = packet(buy.get());
        when(event.getDialogResponseView().getText("v")).thenReturn("1");
        when(event.getDialogResponseView().getText("i0")).thenReturn("draft");
        backend.click(event);
        backend.pending(session);
        backend.click(event);
        assertThat(retained).containsExactly("draft");
        assertThat(answers).containsExactly(7);
    }

    @ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void pendingFrameStillAllowsOneNativeExit(boolean redraw) {
        var leave = new AtomicReference<String>();
        doAnswer(call -> {
            DialogTicket ticket = call.getArgument(2);
            leave.set(ticket.token(new ButtonRole.Cancel()));
            return null;
        }).when(capture).presentLayout(eq(viewer), any(), any(), any(), any(), any());
        String pick = show("buy", 0, 7);
        backend.click(packet(pick));
        backend.pending(session);
        backend.click(packet(pick));
        String inFlight = leave.get();
        if (redraw) show("buy", 0, 8);
        assertThat(leave.get()).isEqualTo(inFlight);
        backend.click(packet(inFlight));
        backend.click(packet(inFlight));
        assertThat(answers).containsExactly(7, -1);
    }

    @Test void scopeTracksTheMessageLocaleInBothPresentations() {
        var language = new AtomicReference<>("zh");
        var logger = mock(Logger.class);
        var resolver = new ConfiguredLocaleResolver(language::get, () -> "en", logger);
        try (var engine = new TextEngine(resolver,logger)) {
            var messages = engine.messagesFor("ultitools");
            var layout = Layout.<Integer>builder(title).root(Node.text(title)).build();
            for (var presenter : List.of(capture,mock(DialogPresenter.class))) {
                var dialogs = new DialogBackend(messages,presenter,logger,s -> "Test");
                language.set("zh");
                assertThat(dialogs.prepare(session,layout,UiPage.Labels.DEFAULT).scope().locale()).isEqualTo(Locale.CHINESE);
                language.set("auto");
                assertThat(dialogs.prepare(session,layout,UiPage.Labels.DEFAULT).scope().locale()).isEqualTo(Locale.US);
            }
        }
    }

    @Test void rejectsSpoofedConnectionsPlayersAndIdsWithoutSpendingTheValidClick() {
        var token = show("open",0,41);
        var other = mock(Player.class);
        doReturn(viewer.getUniqueId()).when(other).getUniqueId();
        when(connection.getPlayer()).thenReturn(other);
        backend.click(packet(token));
        when(connection.getPlayer()).thenReturn(viewer);
        var wrong = mock(PlayerGameConnection.class);
        when(viewer.getConnection()).thenReturn(wrong);
        backend.click(packet(token));
        when(viewer.getConnection()).thenReturn(connection);
        var event = packet(token);
        when(event.getIdentifier()).thenReturn(Key.key("test:layout"));
        backend.click(event);
        var empty = packet(token);
        when(empty.getDialogResponseView()).thenReturn(null);
        backend.click(empty);
        for (String bad : Arrays.asList(null,"",token+"0",token.substring(0,25)+"1","2"+token.substring(1),"x".repeat(200)))
            backend.click(packet(bad));
        assertThat(answers).isEmpty();
        backend.click(packet(token));
        backend.click(packet(token));
        assertThat(answers).containsExactly(41);
    }

    @Test void tenDelayedClicksAdvanceTenFramesUsingTheCurrentAction() {
        String server = show("add", 0, 1);
        String client = server;
        for (int i = 0; i < 10; i++) {
            // The server can redraw each tick but the client sees an update only every third click.
            if (i % 3 == 0) client = server;
            int before = answers.size();
            backend.click(packet(client));
            if (answers.size() > before) server = show("add", 0, answers.size() + 1);
            now += 50_000_000;
        }
        assertThat(answers).containsExactly(1,2,3,4,5,6,7,8,9,10);
    }

    private Accordion<Integer> fold() {
        return Accordion.of(List.of(
                Accordion.Section.of(GroupItem.of("first", title, 1), Controls.button(title, 3).key("inside")),
                Accordion.Section.of(GroupItem.of("second", title, 2), Node.text(title))));
    }

    @Test void tenClicksOnTheStationaryHeaderToggleTenTimesAcrossRowChanges() {
        var accordion = fold();
        var frame = show(session, accordion);
        var token = frame.hits().tokens().get(0);
        for (int i = 1; i <= 10; i++) {
            now += 50_000_000;
            backend.click(packet(token));
            backend.click(packet(token)); // A second delivery cannot spend the same frame twice.
            assertThat(answers).hasSize(i).containsOnly(1);
            accordion = accordion.expanded(accordion.toggle("first"));
            int rows = frame.hits().rows();
            frame = show(session, accordion);
            assertThat(frame.hits().rows()).isNotEqualTo(rows).isLessThanOrEqualTo(13);
        }
    }

    @Test void expandingOverTheSecondHeaderGuardsTheNewButtonAndRetiresTheOldToken() {
        var closed = show(session, fold());
        var old = closed.hits().tokens().get(1);
        backend.click(packet(closed.hits().tokens().get(0)));
        var open = show(session, fold().expanded(Set.of("first")));
        var before = closed.hits().positions().get("second").getFirst();
        var after = open.hits().positions().get("inside").getFirst();
        assertThat(before.y() + before.height() / 2).isBetween(after.y(), after.y() + after.height() - 1);
        assertThat(before.x() + before.width() / 2).isBetween(after.x(), after.x() + after.width() - 1);
        var button = open.hits().tokens().get(open.drawing().actions().indexOf(3));
        now = 299_999_999;
        backend.click(packet(button));
        now++;
        backend.click(packet(old));
        assertThat(answers).containsExactly(1);
        backend.click(packet(button));
        assertThat(answers).containsExactly(1, 3);
    }

    @Test void tallPageStillGuardsTheSameLocalTargetForThreeHundredMilliseconds() {
        var target = Node.target(title, 1, Node.<Integer>space(32,12)).key("top");
        var first = show(session, target);
        var next = show(session, Node.column(0, target, Node.space(1, 100)));
        assertThat(next.hits().rows()).isGreaterThanOrEqualTo(14);
        assertThat(next.hits().positions()).isEqualTo(first.hits().positions());
        now = 299_999_999;
        backend.click(packet(next.hits().tokens().get(0)));
        now++;
        backend.click(packet(first.hits().tokens().get(0)));
        assertThat(answers).isEmpty();
        backend.click(packet(next.hits().tokens().get(0)));
        assertThat(answers).containsExactly(1);
    }

    @Test void actionButtonsRequireAnExplicitRecordKeyToRepeat() {
        for (var button : List.of(Controls.button(title, 1),
                Alert.<Integer>builder(title).action(title, 1).build(),
                EmptyState.<Integer>builder(title).action(title, 1).build())) {
            var plain = show(session, button).hits();
            assertThat(show(session, button).hits().stable()).isEmpty();
            assertThat(plain.positions()).isEmpty();
            var keyed = show(session, button.key("item-a")).hits();
            var same = show(session, button.key("item-a")).hits();
            assertThat(same.stable()).containsExactly(0);
            assertThat(same.tokens()).isEqualTo(keyed.tokens());
            var other = show(session, button.key("item-b")).hits();
            assertThat(other.stable()).isEmpty();
            assertThat(other.actions()).doesNotContainKey(keyed.tokens().get(0));
        }
    }

    @Test void stepperRepeatsTheCurrentIncrementUntilItIsDisabled() {
        var first = show(session, Controls.stepper(title, 5, 1, 7, n -> n));
        String plus = first.hits().tokens().get(first.drawing().actions().indexOf(6));
        backend.click(packet(plus));
        show(session, Controls.stepper(title, 6, 1, 7, n -> n));
        backend.click(packet(plus));
        assertThat(answers).containsExactly(6, 7);
        var limit = show(session, Controls.stepper(title, 7, 1, 7, n -> n));
        now += 300_000_000;
        backend.click(packet(plus));
        assertThat(answers).containsExactly(6, 7);
        backend.click(packet(limit.hits().tokens().get(0)));
        assertThat(answers).containsExactly(6, 7, 6);
    }

    @Test void onlyTheOwnerCanSpendARepeatedTokenOnceBeforeTheNextRedraw() {
        var token = show("add", 0, 1);
        backend.click(packet(token));
        show("add", 0, 2);
        var other = mock(Player.class);
        doReturn(viewer.getUniqueId()).when(other).getUniqueId();
        when(connection.getPlayer()).thenReturn(other);
        backend.click(packet(token));
        assertThat(answers).containsExactly(1);
        when(connection.getPlayer()).thenReturn(viewer);
        backend.click(packet(token));
        backend.click(packet(token));
        assertThat(answers).containsExactly(1, 2);
    }

    @Test void replacedSessionCannotInheritEvenAnIdenticalTarget() {
        var old = show("add", 0, 1);
        var next = mock(UiSession.class);
        when(next.viewer()).thenReturn(viewer);
        when(next.isOpen()).thenReturn(true);
        var current = show(next, Node.target(title, 2, Node.<Integer>space(32,12)).key("add"));
        backend.click(packet(old));
        assertThat(answers).isEmpty();
        backend.click(packet(current.hits().tokens().get(0)));
        assertThat(answers).containsExactly(2);
    }

    @Test void pendingPurchaseRevokesOldClicksEvenAfterTheGuardExpires() {
        var old = show("buy", 0, 1);
        backend.click(packet(old));
        backend.click(packet(old));
        backend.pending(session);
        for (int i = 0; i < 10; i++) backend.click(packet(old));
        var fresh = show("buy", 0, 2);
        now = 299_999_999;
        backend.click(packet(fresh));
        now++;
        backend.click(packet(old));
        assertThat(answers).containsExactly(1);
        backend.click(packet(fresh));
        assertThat(answers).containsExactly(1, 2);
    }

    @Test void switchingPresentationRetainsTheAuthorKeyButNotQueuedClickTokens() {
        var form = Form.builder(title).input(TextInput.builder("note",title).build()).build();
        var layout = FormPage.of(form, r -> 0).below("below/add", Controls.button(title, 1)).build();
        var tokens = new ArrayList<String>();
        org.mockito.stubbing.Answer<Void> captureToken = call -> {
            DialogModel model = call.getArgument(1);
            DialogTicket ticket = call.getArgument(2);
            var role = (ButtonRole.Control) model.buttons().get(1).role();
            assertThat(role.key()).isEqualTo("below/add");
            tokens.add(ticket.token(role));
            return null;
        };
        doAnswer(captureToken).when(capture).presentLayout(eq(viewer), any(), any(), any(), any(), any());
        doAnswer(captureToken).when(capture).present(eq(viewer), any(), any(), eq(form));
        for (boolean plain : List.of(false, true, false)) {
            when(capture.withoutPanelPack(viewer)).thenReturn(plain);
            var frame = backend.prepare(session, layout, UiPage.Labels.DEFAULT);
            backend.layout(session, frame, exit, answers::add, callbacks, values -> fail("Unexpected submit"));
        }
        assertThat(tokens).hasSize(3).doesNotHaveDuplicates();
    }

    @Test void delayedNativeControlUsesCurrentActionWithoutRestoringAnOlderDraft() {
        var note = TextInput.builder("note", title).build();
        var form = Form.builder(title).input(note).build();
        var tokens = new ArrayList<String>();
        var retained = new ArrayList<String>();
        doAnswer(call -> {
            DialogTicket ticket = call.getArgument(2);
            DialogModel model = call.getArgument(1);
            var role = model.buttons().get(1).role();
            String token = ticket.token(role);
            tokens.add(token);
            assertThat(ticket.payload(role).string()).isEqualTo("{u:\""+token+"\",v:\""+tokens.size()+"\"}");
            return null;
        }).when(capture).presentLayout(eq(viewer), any(), any(), any(), any(), any());
        for (String value : List.of("one", "newer", "stale")) {
            var layout = FormPage.of(form, r -> 0).below("add", Controls.button(title, tokens.size()+1)).build();
            var frame = backend.prepare(session, layout, UiPage.Labels.DEFAULT);
            backend.layout(session, frame, exit, answers::add, callbacks,
                    values -> fail("Unexpected submit"), (button, values) -> {
                        retained.add(values.get(note));
                        answers.add(frame.controls().get(button.index()));
                    });
            when(session.wasShown()).thenReturn(true);
            int source = value.equals("stale") ? 1 : tokens.size();
            var click = packet(tokens.get(source - 1));
            when(click.getDialogResponseView().getText("v")).thenReturn(Integer.toString(source));
            when(click.getDialogResponseView().getText("i0")).thenReturn(value);
            backend.click(click);
        }
        assertThat(answers).containsExactly(1, 2, 3);
        assertThat(retained).containsExactly("one", "newer", "newer");
    }

    @Test void transitionDependsOnTheKeyAndVisibleLocationAndNeverResurrectsAnOldToken() {
        var one = show("plus",0,1);
        backend.click(packet(one));
        var two = show("plus",0,2);
        backend.click(packet(one));
        backend.click(packet(two));
        var moved = show("plus",1,3);
        backend.click(packet(moved));
        now = 299_999_999;
        backend.click(packet(moved));
        assertThat(answers).containsExactly(1,2);
        now++;
        backend.click(packet(one));
        assertThat(answers).containsExactly(1,2);
        backend.click(packet(moved));
        var different = show("buy",1,4);
        backend.click(packet(different));
        now += 300_000_000;
        backend.click(packet(moved));
        assertThat(answers).containsExactly(1,2,3);
        backend.click(packet(different));
        assertThat(answers).containsExactly(1,2,3,4);
    }

    @Test void waitingRevokesTargetsAndBreaksTheStableKeyChain() {
        var old = show("plus",0,1);
        backend.page(session,Notice.builder(title).build(),exit,a -> answers.add(7),callbacks,null);
        backend.click(packet(old));
        var fresh = show("plus",0,2);
        backend.click(packet(fresh));
        assertThat(answers).isEmpty();
        now = 300_000_000;
        backend.click(packet(fresh));
        assertThat(answers).containsExactly(2);
    }

    @Test void onlyOneOfConcurrentDeliveriesCanClaimTheTicket() throws Exception {
        var event = packet(show("plus",0,1));
        var start = new CyclicBarrier(8);
        try (var executor = Executors.newFixedThreadPool(8)) {
            var futures = new ArrayList<Future<?>>();
            for (int i=0; i<8; i++) futures.add(executor.submit(() -> {
                start.await(5,TimeUnit.SECONDS);
                backend.click(event);
                return null;
            }));
            for (var f : futures) f.get(10,TimeUnit.SECONDS);
        }
        assertThat(answers).containsExactly(1);
    }

    @Test void closedOrRetiredFramesCannotDeliver() {
        var event = packet(show("plus",0,1));
        when(session.isOpen()).thenReturn(false);
        backend.click(event);
        backend.close(session);
        when(session.isOpen()).thenReturn(true);
        backend.click(event);
        assertThat(answers).isEmpty();
    }

    @NeedsSprites
    @Test void denseCurvesAndOverlappingMotionRetryAsPackedPixels() {
        var messages = mock(Messages.class);
        when(messages.render(any(Text.class),any(Audience.class))).thenReturn(Component.text("Read"));
        var delivery = mock(PanelDelivery.class);
        when(delivery.ready(viewer)).thenReturn(true);
        when(delivery.componentTheme()).thenReturn(Theme.LIGHT);
        when(delivery.motion()).thenReturn(mock(PanelMotion.class));
        var packed = ClockedDialogs.create(messages,delivery,mock(Logger.class),"Test",() -> now);
        var nodes = new ArrayList<Node<Integer>>();
        for (int step : new int[]{4,1}) {
            var line = Shape.polyline().width(288).height(60).color(9);
            for (int x=0; x<288; x+=step) line.point(x,x/step%2==0 ? 5 : 50);
            nodes.add(line.build());
        }
        nodes.add(Node.stack(64,40,List.of(
                Node.at(0,0,Shape.shimmer().width(64).height(40).build()),
                Node.at(3,3,Node.text(title)))));
        nodes.add(Node.stack(64,40,List.of(
                Node.at(0,0,Shape.shimmer().width(64).height(40).build()),
                Node.at(0,0,Shape.circle().size(16).build()))));
        for (var node : nodes) {
            var layout = Layout.<Integer>builder(title).appearance(Layout.Appearance.FULL).root(node).build();
            when(delivery.curves(viewer)).thenReturn(false);
            var original = packed.prepare(session,layout,UiPage.Labels.DEFAULT);
            assertThat(original.page()).isNotNull();
            when(delivery.curves(viewer)).thenReturn(true);
            for (int i=0; i<2; i++) {
                var frame = packed.prepare(session,layout,UiPage.Labels.DEFAULT);
                assertThat(frame.page()).isNotNull();
                assertThat(frame.page().body()).isEqualTo(original.page().body());
            }
        }
    }

    @NeedsSprites
    @Test void motionSettingIsReadAtEveryOpenWithoutChangingTargets() {
        var messages = mock(Messages.class);
        when(messages.render(any(Text.class),any(Audience.class))).thenReturn(Component.text("Read"));
        var delivery = mock(PanelDelivery.class);
        var motion = mock(PanelMotion.class);
        when(delivery.ready(viewer)).thenReturn(true);
        when(delivery.componentTheme()).thenReturn(Theme.LIGHT);
        when(delivery.motion()).thenReturn(motion);
        var packed = ClockedDialogs.create(messages,delivery,mock(Logger.class),"Test",() -> now);
        var target = Node.target(title, 42, Node.<Integer>space(32,12)).key("go");
        var layout = Layout.<Integer>builder(title).root(Node.row(0,Spinner.of(title),
                Skeleton.of(title,16),target)).build();
        var captured = backend.prepare(session,layout,UiPage.Labels.DEFAULT);
        assertThat(captured.page()).isNull();
        assertThat(captured.drawing()).isNotNull();
        for (boolean enabled : new boolean[]{true,false,true}) {
            when(motion.enabled()).thenReturn(enabled);
            var frame = packed.prepare(session,layout,UiPage.Labels.DEFAULT);
            assertThat(frame.page()).isNotNull();
            var json = GsonComponentSerializer.gson().serialize(frame.page().body());
            assertThat(json).contains("motion/spinner","motion/bar0","motion/bar1",frame.hits().tokens().get(0));
            assertThat(json.contains("/static")).isEqualTo(!enabled);
            assertThat(frame.hits().positions()).isEqualTo(captured.hits().positions());
            assertThat(frame.drawing().actions()).isEqualTo(List.of(42));
        }
    }

    @Test void retiringPageReleasesItsFadeOnce() {
        var ticket = new DialogTicket(viewer.getUniqueId(),"Test",mock(Logger.class),exit,
                (role,response) -> {},cause -> {},null);
        Runnable release = mock(Runnable.class);
        ticket.releaseOnClose(release);
        ticket.shown();
        verifyNoInteractions(release);
        assertThat(ticket.invalidate()).isTrue();
        assertThat(ticket.invalidate()).isFalse();
        verify(release).run();
    }

    static List<Theme> fadeThemes() { return List.of(Theme.DARK,Theme.LIGHT); }

    @ParameterizedTest
    @MethodSource("fadeThemes")
    void packedFadeUsesThemeAndPageLifetime(Theme theme) {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        try (var factory = mockStatic(DialogInstancesProvider.class);
             var dialogs = mockStatic(Dialog.class);
             var stacks = mockStatic(ItemStack.class);
             var dyes = mockStatic(DyedItemColor.class);
             var cooldowns = mockStatic(UseCooldown.class)) {
            var provider = mock(DialogInstancesProvider.class);
            var base = mock(DialogBase.Builder.class, RETURNS_SELF);
            var builder = mock(ItemDialogBody.Builder.class, RETURNS_SELF);
            var veil = mock(ItemDialogBody.class);
            var stack = mock(ItemStack.class);
            var dye = mock(DyedItemColor.class);
            var dialog = mock(Dialog.class);
            var cooldown = mock(UseCooldown.Builder.class, RETURNS_SELF);
            factory.when(DialogInstancesProvider::instance).thenReturn(provider);
            dialogs.when(() -> Dialog.create(any())).thenReturn(dialog);
            stacks.when(() -> ItemStack.of(Material.PAPER)).thenReturn(stack);
            dyes.when(() -> DyedItemColor.dyedItemColor(Color.fromRGB(theme.background()))).thenReturn(dye);
            cooldowns.when(() -> UseCooldown.useCooldown(.4f)).thenReturn(cooldown);
            when(provider.dialogBaseBuilder(any())).thenReturn(base);
            when(provider.actionButtonBuilder(any())).thenReturn(mock(ActionButton.Builder.class, RETURNS_SELF));
            when(provider.itemDialogBodyBuilder(stack)).thenReturn(builder);
            when(builder.build()).thenReturn(veil);
            var delivery = mock(PanelDelivery.class);
            var motion = mock(PanelMotion.class, withSettings().useConstructor().defaultAnswer(CALLS_REAL_METHODS));
            when(delivery.motion()).thenReturn(motion);
            backend = ClockedDialogs.create(mock(Messages.class),delivery,mock(Logger.class),"Test",() -> now);
            sendFrame(theme,"Orders",17);
            verify(base).body(argThat(body -> body.size() == 2 && body.contains(veil)));
            verify(stack).setData(DataComponentTypes.DYED_COLOR,dye);
            var order = inOrder(viewer);
            order.verify(viewer).setCooldown(PanelMotion.GROUP,24);
            order.verify(viewer).showDialog(dialog);
            sendFrame(theme,"Orders",17);
            verify(viewer,times(1)).setCooldown(PanelMotion.GROUP,24);
            sendFrame(theme,"Details",17);
            verify(viewer,times(2)).setCooldown(PanelMotion.GROUP,24);
            backend.close(session);
            verify(viewer,times(2)).setCooldown(PanelMotion.GROUP,0);
            clearInvocations(viewer,base,provider);
            sendFrame(theme,"Details",18);
            verify(base).body(argThat(body -> body.size() == 1 && !body.contains(veil)));
            verify(provider,never()).itemDialogBodyBuilder(any());
            verify(viewer,never()).setCooldown(eq(PanelMotion.GROUP),anyInt());
            verify(viewer).showDialog(dialog);
        } finally {
            MockBukkitHelper.safeUnmock();
        }
    }

    private void sendFrame(Theme theme, String name, int rows) {
        var layout = Layout.<Integer>builder(Text.plain(name)).theme(theme).root(Node.text(title)).build();
        var leave = new PanelLayout.Action(Component.text("Leave"),null,new ButtonRole.Cancel(),288);
        var page = new PanelLayout.Page(Component.empty(),Component.text("Body"),300,List.of(leave),null,1,true,true);
        var hits = new LayoutHits(Map.of(),Map.of(),Map.of(),Map.of(),Set.of(),rows,0);
        var frame = new DialogBackend.Prepared<>(layout,null,null,hits,null,page);
        backend.layout(session,frame,exit,answers::add,callbacks);
    }

    private Logger packedLogger() {
        var logger = mock(Logger.class);
        var delivery = mock(PanelDelivery.class);
        when(delivery.ready(viewer)).thenReturn(true);
        when(delivery.componentTheme()).thenReturn(Theme.LIGHT);
        when(delivery.motion()).thenReturn(mock(PanelMotion.class));
        var messages = mock(Messages.class);
        when(messages.render(any(Text.class),any(Audience.class))).thenReturn(Component.text("Read"));
        backend = ClockedDialogs.create(messages,delivery,logger,"Test",() -> now);
        return logger;
    }

    private Form dozenFields() {
        var fields = Form.builder(title);
        for (int i=0;i<12;i++) fields.input(TextInput.builder("f"+i,title).build());
        return fields.build();
    }

    @Test void fullHeightFormAllowsFourExtraButtons() {
        packedLogger();
        var page = FormPage.of(dozenFields(),r -> 1);
        for (int i=0;i<4;i++) page.below("b"+i,Controls.button(title,i+2));
        var frame = backend.prepare(session,page.build(),UiPage.Labels.DEFAULT);
        assertThat(frame.drawing()).isNotNull();
        assertThat(frame.model().inputs()).hasSize(12);
    }

    @Test void bothHeightLimitsAppearInOneWarning() {
        var logger = packedLogger();
        var page = FormPage.of(dozenFields(),r -> 1).header(Node.text(title),149).build();
        assertThat(backend.prepare(session,page,UiPage.Labels.DEFAULT).drawing()).isNull();
        verify(logger).warning(matches(".*687 pixels.*limit 540.*171 pixels.*limit 162.*"));
    }

    @Test void frameworkCapacityWarnsOnceAndKeepsNativeInputs() {
        var logger = packedLogger();
        var fields = Form.builder(title);
        for (int i=0;i<13;i++) fields.input(TextInput.builder("f"+i,title).build());
        var layout = FormPage.of(fields.build(),r -> 1).build();
        for (int i=0;i<2;i++) {
            var frame = backend.prepare(session,layout,UiPage.Labels.DEFAULT);
            assertThat(frame.drawing()).isNull();
            assertThat(frame.model().inputs()).hasSize(13);
        }
        verify(logger).warning(matches(".*577 pixels.*limit 540.*"));
    }

    @Test void decoratedContentKeepsFormattingByUsingNativeText() {
        var messages = mock(Messages.class);
        var label = Component.text("former price").decorate(net.kyori.adventure.text.format.TextDecoration.STRIKETHROUGH);
        when(messages.render(any(Text.class),any(Audience.class))).thenReturn(label);
        backend = ClockedDialogs.create(messages,capture,mock(Logger.class),"Test",() -> now);
        var layout = Layout.<Integer>builder(title).root(Node.text(title)).build();
        assertThat(backend.prepare(session,layout,UiPage.Labels.DEFAULT).drawing()).isNull();
        var form = Form.builder(title).input(TextInput.builder("note",title).build()).build();
        var frame = backend.prepare(session,FormPage.of(form,r -> 1).build(),UiPage.Labels.DEFAULT);
        assertThat(frame.drawing()).isNull();
        assertThat(frame.model().inputs().getFirst().label()).isEqualTo(label);
    }

    @Test void changingDimensionsReportOnlyTheFirstFailureOfEachPart() {
        var logger = packedLogger();
        var form = Form.builder(title).input(TextInput.builder("note",title).build()).build();
        for (int width = 109; width < 209; width++) {
            var oversized = Node.<Integer>space(width, 10);
            var submit = FormPage.of(form,r -> 1).render(FormPart.SUBMIT,ctx -> oversized).build();
            var leave = FormPage.of(form,r -> 1).render(LayoutPart.LEAVE,ctx -> oversized).build();
            assertThat(backend.prepare(session,submit,UiPage.Labels.DEFAULT).drawing()).isNull();
            assertThat(backend.prepare(session,leave,UiPage.Labels.DEFAULT).drawing()).isNull();
        }
        verify(logger,times(2)).warning(anyString());
        verify(logger).warning(matches(".*SUBMIT.*109.*108.*"));
        verify(logger).warning(matches(".*LEAVE.*109.*108.*"));
    }

    @Test void eachCauseIsReportedOnceWithoutLeakingArbitraryText() {
        var logger = packedLogger();
        for (int i=0; i<2; i++) for (String id : List.of("plate/1","missing\nname")) {
            var page = Layout.<Integer>builder(title).root(TestNodes.sprite(id,150,17,0)).build();
            assertThat(backend.prepare(session,page,UiPage.Labels.DEFAULT).drawing()).isNull();
        }
        verify(logger).warning(contains("plate/1"));
        verify(logger).warning(contains("Unknown"));
        verify(logger,times(2)).warning(anyString());
        verify(logger,never()).warning(contains("\n"));
    }
}
