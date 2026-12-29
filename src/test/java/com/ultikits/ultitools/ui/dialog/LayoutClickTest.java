package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.text.*;
import com.ultikits.ultitools.text.internal.ConfiguredLocaleResolver;
import com.ultikits.ultitools.text.internal.TextEngine;
import com.ultikits.ultitools.ui.*;
import com.ultikits.ultitools.ui.dialog.layout.LayoutHits;
import com.ultikits.ultitools.ui.dialog.panel.PanelDelivery;
import com.ultikits.ultitools.ui.layout.Node;
import io.papermc.paper.connection.PlayerGameConnection;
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
        when(viewer.getUniqueId()).thenReturn(UUID.randomUUID());
        when(viewer.locale()).thenReturn(Locale.US);
        when(viewer.getConnection()).thenReturn(connection);
        when(connection.getPlayer()).thenReturn(viewer);
        when(session.viewer()).thenReturn(viewer);
        when(session.isOpen()).thenReturn(true);
        backend = ClockedDialogs.create(messages,capture,mock(Logger.class),"Test",() -> now);
    }

    private String show(String key, int x, int value) {
        var target = new Node.Target<>(title,value,null,key,new Node.Space<Integer>(32,12));
        var page = Layout.<Integer>builder(title).root(Node.row(0,new Node.Space<>(x,0),target)).build();
        var frame = backend.prepare(session,page,UiPage.Labels.DEFAULT);
        backend.layout(session,frame,exit,answers::add,callbacks);
        when(session.wasShown()).thenReturn(true);
        return frame.hits().tokens().get(0);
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

    @Test void eachCauseIsReportedOnceWithoutLeakingArbitraryText() {
        var logger = mock(Logger.class);
        var delivery = mock(PanelDelivery.class);
        when(delivery.ready(viewer)).thenReturn(true);
        var messages = mock(Messages.class);
        when(messages.render(any(Text.class),any(Audience.class))).thenReturn(Component.text("Read"));
        backend = ClockedDialogs.create(messages,delivery,logger,"Test",() -> now);
        for (int i=0; i<2; i++) for (String id : List.of("plate/1","missing\nname")) {
            var page = Layout.<Integer>builder(title).root(new Node.Sprite<>(id,150,17,0)).build();
            assertThat(backend.prepare(session,page,UiPage.Labels.DEFAULT).drawing()).isNull();
        }
        verify(logger).warning(contains("plate/1"));
        verify(logger).warning(contains("Unknown"));
        verify(logger,times(2)).warning(anyString());
        verify(logger,never()).warning(contains("\n"));
    }
}
