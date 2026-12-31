package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.ui.CloseCause;
import com.ultikits.ultitools.ui.CloseReason;
import com.ultikits.ultitools.ui.Form;
import com.ultikits.ultitools.ui.UiBackend.BackendCallbacks;
import com.ultikits.ultitools.ui.UiIntent;
import com.ultikits.ultitools.ui.UiResult;
import com.ultikits.ultitools.ui.UiSession;
import com.ultikits.ultitools.ui.dialog.layout.LayoutHits;
import io.papermc.paper.dialog.DialogResponseView;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.logging.Logger;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.nbt.api.BinaryTagHolder;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** Owns the callbacks and opaque native button names for one visible frame. */
@ApiStatus.Internal
public final class DialogTicket {
    private static final long TRANSITION_NANOS = Duration.ofMillis(300).toNanos();
    private final @Nullable LongSupplier transitionClock;
    private long shownAt;
    private final Map<String, ButtonRole> buttons = new HashMap<>();
    private final Map<String,Runnable> turns = new HashMap<>();
    private String exitToken;
    private volatile LayoutHits hits;
    private boolean layout;
    private boolean detailLines;
    private Runnable release;

    private boolean formPage;
    private Mailbox mailbox;
    private boolean acceptingControls = true;
    private final Set<String> stableControls = new HashSet<>();
    private long sequence;
    private Form form;
    private DraftHandlers drafts;
    private final Set<ButtonRole.Control> navigation = new HashSet<>();

    record DraftHandlers(Function<DialogResponseView, Supplier<UiResult<?>>> decode,
                         BiConsumer<ButtonRole.Control, UiResult<?>> deliver) {}

    private record ControlPosition(int row, String key, boolean layout) {}
    private final Map<ControlPosition,String> rowTokens = new HashMap<>();
    private final Map<ButtonRole.Control,String> identities = new HashMap<>();
    private final UUID viewerId;
    private final String ownerName;
    private final Logger logger;
    private final AtomicBoolean showing = new AtomicBoolean();
    private final AtomicReference<Callbacks> handler;
    private final AtomicBoolean claimed = new AtomicBoolean();
    private final @Nullable AtomicReference<Runnable> exit;

    void detailLines(boolean enabled) { detailLines = enabled; }
    boolean detailLines() { return detailLines; }

    // Queued clicks carry only an opaque identity in a shared, detachable mailbox.
    // A redraw carries identities forward only for unchanged keys at the same position.
    private static final class Mailbox {
        DialogTicket active;
        final Deque<String> clicks = new ArrayDeque<>();
        Supplier<UiResult<?>> latest;
        long newest;
    }

    void controls(DialogTicket old, Form current, List<DialogModel.Button> buttons,
                  Predicate<ButtonRole.Control> discards, DraftHandlers handlers) {
        drafts = handlers;
        form = current;
        boolean reuse = old != null && old.acceptingControls && old.mailbox != null && current == old.form;
        mailbox = reuse ? old.mailbox : new Mailbox();
        sequence = reuse ? old.sequence + 1 : 1;
        // Disabled rows occupy space but have no action index or token.
        for (int row = 0; row < buttons.size(); row++) {
            if (buttons.get(row).role() instanceof ButtonRole.Control role) {
                if (discards.test(role)) {
                    navigation.add(role);
                    continue;
                }
                var position = new ControlPosition(row, role.key(), layout);
                bindControl(position, role, reuse ? old.rowTokens.get(position) : null);
            }
        }
    }

    private void bindControl(ControlPosition position, ButtonRole.Control role, @Nullable String previous) {
        String token;
        if (previous == null) {
            token = "b." + LayoutHits.nonce();
        } else {
            token = previous;
            stableControls.add(token);
        }
        rowTokens.put(position, token);
        identities.put(role, token);
    }

    private void drain() {
        while (!claimed.get() && !mailbox.clicks.isEmpty()) {
            var id = mailbox.clicks.removeFirst();
            for (var entry : identities.entrySet()) if (entry.getValue().equals(id)) {
                if (claimed.compareAndSet(false, true)) drafts.deliver().accept(entry.getKey(), mailbox.latest.get());
                return;
            }
        }
    }

    void stopRepeats() {
        acceptingControls = false;
        if (mailbox != null) {
            mailbox.clicks.clear();
            mailbox.latest = null;
        }
    }

    void transferTo(DialogTicket next) {
        if (mailbox != null && mailbox == next.mailbox) mailbox.active = next;
    }

    void layout(LayoutHits targets) { layout(targets, false); }

    void layout(LayoutHits targets, boolean formPage) {
        this.formPage = formPage;
        layout = true;
        hits = targets;
    }

    /**
     * Retains the typed callbacks only until the first answer or invalidation.
     * @param <R> the intent's answer type
     */
    <R> DialogTicket(UiSession<R> session, BackendCallbacks<R> callbacks, DialogAnswers answers, Logger logger,
                     String ownerName, @Nullable DialogModel packed, Runnable showError) {
        exit = null;
        transitionClock = null;
        viewerId = session.viewer().getUniqueId();
        this.logger = logger;
        this.ownerName = ownerName;
        UiIntent<R> intent = session.intent();
        handler = new AtomicReference<>(new Callbacks(
                (role, response) -> report(() -> answers.read(intent, role, response, ownerName, packed, false),
                        callbacks, callbacks::completed, showError),
                callbacks::interrupted, () -> callbacks.closed(CloseReason.UNSUPPORTED)));
    }

    DialogTicket(UUID viewerId, String ownerName, Logger logger, AtomicReference<Runnable> exit,
                 BiConsumer<ButtonRole, @Nullable DialogResponseView> click, Consumer<CloseCause> interrupt, @Nullable LongSupplier transitionClock) {
        this.transitionClock = transitionClock;
        this.viewerId = viewerId;
        this.ownerName = ownerName;
        this.logger = logger;
        this.exit = exit;
        handler = new AtomicReference<>(new Callbacks(click, interrupt, () -> interrupt.accept(CloseCause.OTHER)));
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public boolean showing() { return showing.get(); }
    String ownerName() { return ownerName; }
    boolean isPage() { return exit != null; }

    // Escape is a session action. A packet in flight during a redraw must still close it.
    void inheritExit(@Nullable DialogTicket previous) {
        if (previous != null && exit != null && exit == previous.exit) exitToken = previous.exitToken; // NOPMD - only the same session callback instance may reuse the token
    }

    String token(ButtonRole role) {
        boolean leave = isPage() && role instanceof ButtonRole.Cancel;
        String token = role instanceof ButtonRole.Control control ? identities.get(control) : null;
        if (token == null) token = leave && exitToken != null ? exitToken : "b." + LayoutHits.nonce();
        if (leave) exitToken = token;
        buttons.put(token, role);
        return token;
    }

    BinaryTagHolder payload(ButtonRole role) {
        String token = token(role);
        // The token identifies the operation. Only the draft needs the sending frame's sequence.
        if (role instanceof ButtonRole.Control)
            return BinaryTagHolder.binaryTagHolder("{u:\"" + token + "\",v:\"" + sequence + "\"}");
        return LayoutHits.payload(token);
    }

    String turnToken(Runnable turn) {
        String token = "p." + LayoutHits.nonce();
        turns.put(token,turn);
        return token;
    }

    // The backend has checked the connection and session. A turn never consumes an answer.
    void turn(String token) {
        Runnable next = turns.get(token);
        if (next == null || !showing.get() || transitioning() || claimed.get() || handler.get() == null
                || exit != null && exit.get() == null) return;
        turns.clear();
        try {
            next.run();
        } catch (RuntimeException | LinkageError failure) {
            // Unlike a game interruption, the previous page still needs dismissal on close.
            var current = handler.getAndSet(null);
            logger.warning("Dialog page failed for owner " + ownerName + ": " + pageDiagnostic(failure));
            if (current != null) current.turnFailed().run();
        }
    }

    private static String pageDiagnostic(Throwable failure) {
        // Only the framework byte limit has a fixed diagnostic free of dialog content.
        var reason = new StringBuilder(failure instanceof DialogTextLimit ? failure.getMessage() : failure.getClass().getName());
        for (var frame : failure.getStackTrace()) reason.append("\n\tat ").append(frame);
        return reason.toString();
    }

    @Nullable ButtonRole button(String token) { return buttons.get(token); }

    /**
     * Forwards only the value type validated against this same intent.
     * @param <R> the intent's answer type
     */
    static <R> void report(Supplier<UiResult<?>> decode, BackendCallbacks<?> callbacks,
                           Consumer<R> answer, Runnable showError) {
        UiResult<?> result;
        try {
            result = decode.get();
        } catch (VirtualMachineError fatal) {
            callbacks.closed(CloseReason.INTERRUPTED);
            throw fatal;
        }
        if (result instanceof UiResult.Closed<?> closed) {
            callbacks.closed(closed.reason());
            if (closed.reason() == CloseReason.INTERRUPTED) showError.run();
        } else {
            // The decoder only produces the value type of this very intent. The sealed generic SPI erases that relation.
            answer.accept((R) result.value());
        }
    }

    /** Marks the screen visible only after the presenter returns successfully on the entity lane. */
    void shown() {
        if (transitionClock != null) { shownAt = transitionClock.getAsLong(); }
        showing.set(true);
        if (mailbox != null) {
            mailbox.active = this;
            drain();
        }
    }

    /**
     * Accepts an action from Paper without running module code directly.
     * Paper dispatches clicks on the server main thread, which also runs entity-lane close operations.
     * This serialization prevents invalidation between consuming the handler and clearing showing below;
     * the two atomic operations alone do not make that transition safe for concurrent callback dispatch.
     */
    public void accept(ButtonRole role, @Nullable DialogResponseView response, Audience audience) {
        Callbacks current = handler.get();
        if (current == null && exit == null) {
            return;
        }
        if (!(audience instanceof Player player) || !viewerId.equals(player.getUniqueId())) {
            logger.warning("Ignored dialog action from a different audience for owner " + ownerName);
            return;
        }
        if (role instanceof ButtonRole.Control control && mailbox != null) {
            if (navigation.contains(control)) acceptPage(current, control, null);
            else acceptControl(control, response);
            return;
        }
        // An Escape already in flight still belongs to this session after the next frame arrives.
        if (exit != null && role instanceof ButtonRole.Cancel) {
            Runnable leave = exit.getAndSet(null);
            if (leave != null) { leave.run(); }
        } else if (exit != null) {
            acceptPage(current, role, response);
        } else if (handler.compareAndSet(current, null)) {
            showing.set(false);
            current.answer().accept(role, response);
        }
    }

    private void acceptControl(ButtonRole.Control control, @Nullable DialogResponseView response) {
        var live = mailbox.active;
        var id = identities.get(control);
        if (live == null || !live.acceptingControls || !live.showing() || id == null || !live.identities.containsValue(id)
                || mailbox.clicks.size() >= 64) return;
        if (!live.stableControls.contains(id) && live.transitionClock != null
                && live.transitionClock.getAsLong() - live.shownAt < TRANSITION_NANOS) return;
        long source = draftSequence(response);
        if (source < 1 || source > sequence) return;
        if (source >= mailbox.newest) {
            mailbox.newest = source;
            // Never queue the raw packet. Even navigation packets can carry every text field.
            mailbox.latest = live.drafts.decode().apply(response);
        }
        mailbox.clicks.addLast(id);
        live.drain();
    }

    private long draftSequence(@Nullable DialogResponseView response) {
        String value = response == null ? null : response.getText("v");
        if (value == null) return sequence; // Direct presenters already hold the sending ticket.
        if (value.length() > 19) return 0;
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException invalid) {
            return 0;
        }
    }

    private void acceptPage(@Nullable Callbacks current, ButtonRole role, @Nullable DialogResponseView response) {
        if (current == null) { return; }
        LayoutHits targets = hits;
        boolean stable = false;
        if (layout) {
            if (!showing.get() || targets == null) return;
            if (role instanceof ButtonRole.Pick pick && targets.tokens().containsKey(pick.index())) {
                stable = targets.stable().contains(pick.index());
            } else if (!formPage || !(role instanceof ButtonRole.Submit || navigation.contains(role))) return;
        }
        if (!stable && transitioning()) {
            return;
        }
        if (claimed.compareAndSet(false, true)) {
            stopRepeats();
            current.answer().accept(role, response);
        }
    }

    private boolean transitioning() {
        return transitionClock != null && (!showing.get() || transitionClock.getAsLong() - shownAt < TRANSITION_NANOS);
    }

    /** Ends a game-interrupted screen without sending a later clear-dialog packet to a different screen. */
    void interrupt(CloseCause cause) {
        if (!showing.getAndSet(false)) { return; }
        Callbacks current = handler.getAndSet(null);
        if (current != null) { current.interruption().accept(cause); }
    }

    private record Callbacks(BiConsumer<ButtonRole, @Nullable DialogResponseView> answer,
                             Consumer<CloseCause> interruption, Runnable turnFailed) { }

    void releaseOnClose(Runnable callback) { release = callback; }

    /** Drops all references to the intent and callbacks, returning whether a screen still needs dismissal. */
    boolean invalidate() {
        if (release != null) {
            release.run();
            release = null;
        }
        form = null;
        drafts = null;
        if (mailbox != null && mailbox.active == this) {
            mailbox.active = null;
            mailbox.latest = null;
            mailbox.clicks.clear();
        }
        turns.clear();
        buttons.clear();
        hits = null;
        handler.set(null);
        return showing.getAndSet(false);
    }
}
