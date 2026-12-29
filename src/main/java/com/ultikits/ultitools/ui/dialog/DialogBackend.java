package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.Refusals;
import com.ultikits.ultitools.ui.Choice;
import com.ultikits.ultitools.ui.CloseCause;
import com.ultikits.ultitools.ui.CloseReason;
import com.ultikits.ultitools.ui.Confirm;
import com.ultikits.ultitools.ui.Form;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.GridSession;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.Notice;
import com.ultikits.ultitools.ui.SliderInput;
import com.ultikits.ultitools.ui.UiBackend;
import com.ultikits.ultitools.ui.UiIntent;
import com.ultikits.ultitools.ui.UiPage;
import com.ultikits.ultitools.ui.UiSession;
import com.ultikits.ultitools.ui.runtime.PlayerInventoryPreparation;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.logging.Logger;
import net.kyori.adventure.key.Key;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;

/** Paper Dialog renderer for notices, confirmations, forms and choices. */
@ApiStatus.Internal
public final class DialogBackend implements UiBackend {
    static final boolean ESCAPE_CLOSES = false;
    private final LongSupplier nanoTime;
    private final Messages messages;
    private final DialogMapper mapper;
    private final DialogPresenter presenter;
    private final DialogAnswers answers;
    private final Logger logger;
    private final Function<? super UiSession<?>, String> ownerNames;
    private final Map<UiSession<?>, DialogTicket> tickets = new ConcurrentHashMap<>();

    /** Creates an isolated backend; registration and message catalogues belong to runtime wiring. */
    public DialogBackend(Messages messages, DialogPresenter presenter, Logger logger,
                         Function<? super UiSession<?>, String> ownerNames) {
        this(messages, presenter, logger, ownerNames, System::nanoTime);
    }

    DialogBackend(Messages messages, DialogPresenter presenter, Logger logger,
                  Function<? super UiSession<?>, String> ownerNames, LongSupplier nanoTime) {
        this.nanoTime = Objects.requireNonNull(nanoTime, "nanoTime");
        this.messages = messages;
        mapper = new DialogMapper(messages);
        this.presenter = Objects.requireNonNull(presenter, "presenter");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.ownerNames = Objects.requireNonNull(ownerNames, "ownerNames");
        answers = new DialogAnswers(logger);
    }

    private void present(Player viewer, DialogModel model, DialogTicket ticket, UiIntent<?> content) {
        if (presenter instanceof DialogPresenter.Capture capture) { capture.present(viewer, model, ticket, content); }
        else { presenter.show(viewer, model, ticket); }
    }

    @Override public Key id() { return Key.key("ultitools", "dialog"); }
    @Override public int priority() { return 100; }

    @Override
    public boolean supports(UiIntent<?> intent, Player viewer) {
        return switch (intent) {
            case Notice ignored -> true;
            case Confirm ignored -> true;
            case Choice<?> ignored -> true;
            case Form form -> form.inputs().stream().filter(SliderInput.class::isInstance)
                    .map(SliderInput.class::cast).allMatch(DialogBackend::representable);
            case Grid ignored -> false;
            case Layout<?> ignored -> false;
            default -> false;
        };
    }

    /**
     * Bounds the float spacing at the largest absolute endpoint, including negative and zero-crossing ranges.
     * Requiring {@code ULP <= step / 2} bounds nearest-float rounding error by step / 4, leaving a margin before
     * the contract's half-step snap boundary. Equality is accepted; a larger ULP rejects the whole range
     * even when its endpoints and initial value happen to be exactly representable. Endpoint and initial
     * casts are also checked explicitly, and a non-finite or zero float step remains unsupported.
     */
    private static boolean representable(SliderInput slider) {
        float step = (float) slider.step();
        double tolerance = slider.step() / 4;
        float magnitude = (float) Math.max(Math.abs(slider.min()), Math.abs(slider.max()));
        return Float.isFinite(step) && step > 0 && Math.ulp(magnitude) <= slider.step() / 2
                && representable(slider.min(), tolerance) && representable(slider.max(), tolerance)
                && representable(slider.initial(), tolerance);
    }

    private static boolean representable(double value, double tolerance) {
        float single = (float) value;
        return Float.isFinite(single) && Math.abs(value - (double) single) <= tolerance;
    }

    @Override
    public <R> void open(UiSession<R> session, BackendCallbacks<R> callbacks) {
        Player viewer = session.viewer();
        boolean online = viewer.isOnline();
        if (!online || viewer.isDead()) {
            if (online) { callbacks.interrupted(CloseCause.OPEN_REFUSED); } else { callbacks.closed(CloseReason.DISCONNECTED); }
            return;
        }
        DialogModel model = mapper.map(session.intent(), viewer, ESCAPE_CLOSES);
        DialogTicket ticket = new DialogTicket(session, callbacks, answers, logger, ownerNames.apply(session));
        tickets.put(session, ticket);
        PlayerInventoryPreparation.beforeShow(viewer);
        present(viewer, model, ticket, session.intent());
        ticket.shown();
        callbacks.shown();
    }

    /** Presents another frame without clearing the previous one.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public <A> void page(UiSession<?> session, UiIntent<A> content, AtomicReference<Runnable> exit,
                         Consumer<? super A> answer, BackendCallbacks<?> callbacks, DialogMapper.Retry retry) {
        page(session, content, exit, answer, callbacks, retry, UiPage.Labels.DEFAULT);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public <A> void page(UiSession<?> session, UiIntent<A> content, AtomicReference<Runnable> exit,
                         Consumer<? super A> answer, BackendCallbacks<?> callbacks, DialogMapper.Retry retry,
                         UiPage.Labels labels) {
        Player viewer = session.viewer();
        LongSupplier clock = viewer.getServer() instanceof DialogPresenter.TestServer test ? test::dialogNanos : nanoTime;
        boolean waiting = content instanceof Notice && content == session.intent(); // NOPMD - the session owns one distinct waiting notice
        DialogModel model = mapper.page(content, viewer, waiting, retry, labels);
        String owner = ownerNames.apply(session);
        DialogTicket ticket = new DialogTicket(viewer.getUniqueId(), owner, logger, exit, (role, response) -> {
            if (waiting) { return; }
            var result = answers.read(content, role, response, owner);
            if (result.isCompleted()) {
                // As in DialogTicket.report, the decoder validates against this exact typed intent.
                @SuppressWarnings("unchecked") A value = (A) result.value();
                answer.accept(value);
            } else {
                callbacks.closed(CloseReason.PLAYER);
            }
        }, callbacks::interrupted, !waiting && session.wasShown() ? clock : null);
        if (!session.isOpen()) { return; }
        try {
            present(viewer, model, ticket, content);
        } catch (Throwable failure) {
            ticket.invalidate();
            throw failure;
        }
        if (!session.isOpen()) { ticket.invalidate(); return; }
        DialogTicket previous = tickets.put(session, ticket);
        if (previous != null) { previous.invalidate(); }
        ticket.shown();
        callbacks.shown();
    }

    /** Sends the final message in the viewer's locale.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public void notifyViewer(Player viewer, Text message) { messages.send(viewer, message); }

    /** Sends the reason supplied by a page action.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public void replyToRefusal(Player viewer, Throwable failure) {
        Refusals.reply(() -> messages, viewer, failure);
    }

    /** Reports game-driven dismissal only for this backend's shown dialogs, on the server thread. */
    public void interrupt(Player player) { interrupt(player, CloseCause.OTHER); }

    /** Reports a dismissal and what caused it, only for this backend's shown dialogs, on the server thread. */
    public void interrupt(Player player, CloseCause cause) {
        tickets.forEach((session, ticket) -> {
            if (session.viewer().getUniqueId().equals(player.getUniqueId())) { ticket.interrupt(cause); }
        });
    }

    @Override public void update(GridSession session, Grid previous, Grid next) {
        throw new IllegalStateException("Dialogs do not support grids");
    }

    /**
     * Dismisses only a successfully shown, unanswered screen. Paper provides no dialog replacement signal:
     * if another plugin has since shown its own dialog, our later timeout dismissal also closes that dialog.
     */
    @Override
    public void close(UiSession<?> session) {
        DialogTicket ticket = tickets.remove(session);
        if (ticket != null && ticket.invalidate() && session.viewer().isOnline()) {
            presenter.dismiss(session.viewer());
        }
    }
}
