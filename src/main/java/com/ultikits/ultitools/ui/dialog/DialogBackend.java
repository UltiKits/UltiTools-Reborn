package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.internal.FrameworkKeys;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.text.internal.ModuleMessages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.Refusals;
import com.ultikits.ultitools.ui.Choice;
import com.ultikits.ultitools.ui.CloseCause;
import com.ultikits.ultitools.ui.CloseReason;
import com.ultikits.ultitools.ui.Confirm;
import com.ultikits.ultitools.ui.Form;
import com.ultikits.ultitools.ui.FormResponse;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.GridSession;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.runtime.UiRuntime;
import com.ultikits.ultitools.ui.Notice;
import com.ultikits.ultitools.ui.SliderInput;
import com.ultikits.ultitools.ui.UiBackend;
import com.ultikits.ultitools.ui.UiIntent;
import com.ultikits.ultitools.ui.UiResult;
import com.ultikits.ultitools.ui.UiPage;
import com.ultikits.ultitools.ui.UiSession;
import com.ultikits.ultitools.ui.runtime.PlayerInventoryPreparation;
import com.ultikits.ultitools.ui.dialog.layout.*;
import com.ultikits.ultitools.ui.dialog.panel.*;
import com.ultikits.ultitools.ui.layout.*;
import io.papermc.paper.connection.PlayerGameConnection;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import net.kyori.adventure.text.Component;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.logging.Logger;
import net.kyori.adventure.key.Key;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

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
    private final Map<UUID, Active> activeFrames = new ConcurrentHashMap<>();
    private final Set<Warning> reported = ConcurrentHashMap.newKeySet();
    private final Map<UiSession<?>, DialogTicket> tickets = new ConcurrentHashMap<>();

    private record Warning(String owner, String site) {}
    private record Active(UiSession<?> session, DialogTicket ticket, LayoutHits hits, Text title) {}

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

    private record FormPanel(DialogModel model, int band) {}

    private FormPanel formPanel(String owner, UiIntent<?> content, Player viewer, DialogModel plain, DialogMapper.Retry retry) {
        if (!(content instanceof Form form) || !(presenter instanceof PanelDelivery delivery)
                || retry != null && retry.source() != null || !delivery.ready(viewer)) return null;
        try {
            PanelPresenter.checkFormText(plain);
            var theme = plain.theme() == null ? delivery.formTheme() : PageParts.simpleFormTheme(delivery.resolve(plain.theme()));
            var layout = FormPage.of(form, Function.<FormResponse>identity()).theme(theme).build();
            if (retry != null && retry.error() != null) layout = displayLayout(layout,retry);
            var scope = layoutScope(theme, viewer, true);
            DialogModel model;
            try {
                model = compileForm(owner, viewer, layout, scope, plain);
            } catch (LayoutRenderer.FormSize | LayoutRenderer.Failure failure) {
                if (!retryAsBitmap(scope, failure)) throw failure;
                model = compileForm(owner, viewer, layout, layoutScope(theme, viewer, false), plain);
            }
            var root = (FormPage<FormResponse>) layout.root();
            return model == null ? null : new FormPanel(model, root.band(theme));
        } catch (PageParts.CallbackFailure failure) {
            String type = failure.getCause().getClass().getName();
            report(owner, "theme/"+failure.part()+"/"+type,
                    "Using native form after "+failure.part()+" callback threw "+type);
        } catch (FormPage.Overflow overflow) {
            if (reported.add(new Warning(owner, "native/height")))
                logger.fine(heightMessage(owner, overflow));
        } catch (LayoutRenderer.FormSize size) {
            if (reported.add(new Warning(owner, "native/size")))
                logger.fine("Using native form for " + owner + " due to " + size.getMessage());
        } catch (IllegalArgumentException | LayoutRenderer.Failure unavailable) {
            nativeForm(owner, unavailable instanceof LayoutRenderer.Failure known ? known.kind() : "layout or text does not fit ("+unavailable.getClass().getSimpleName()+")");
        } catch (RuntimeException | LinkageError failure) {
            String type = failure.getClass().getName();
            report(owner, failureSite("form", failure), "Using native form after preflight failed with "+type);
        }
        return null;
    }

    private @Nullable DialogModel compileForm(String owner, Player viewer, Layout<FormResponse> layout, BuildScope scope, DialogModel plain) {
        return PanelDelivery.renderFor(presenter,owner,() -> renderForm(owner,viewer,layout,scope,plain));
    }

    /** Null if the form needs the game's own controls. */
    private @Nullable DialogModel renderForm(String owner, Player viewer, Layout<FormResponse> layout, BuildScope scope, DialogModel plain) {
        var root = (FormPage<FormResponse>) layout.root();
        var drawing = Drawing.layout(layout, scope.locale(), scope.measure(), scope.resolve());
        root.checkDrawing(drawing);
        boolean sheet = scrollsAway(viewer, root, drawing);
        if (sheet) {
            if (!onSheet(owner, layout)) return null;
            layout = layout.toBuilder().root(root.withFilledTracks()).build();
            root = (FormPage<FormResponse>) layout.root();
            drawing = Drawing.layout(layout, scope.locale(), scope.measure(), scope.resolve());
        }
        var renderer = new LayoutRenderer(LayoutFonts.INSTANCE, LayoutSprites.INSTANCE);
        if (sheet) renderer.onSheet();
        var leave = plain.exit() == null ? plain.buttons().getLast() : plain.exit();
        var page = renderer.compile(layout, drawing, LayoutHits.of(drawing, 1, null), scope, leave.label(),
                message -> report(owner, message.startsWith("Icon") ? "alignment" : "large", message));
        renderer.collectClippedLabels(drawing,scope);
        var model = FormPageInputs.packed(plain, page, leave, layout.controlTheme(), root, scope, renderer, new ArrayList<>());
        // Below the title, only a truncated validation message can create a passive hit.
        // Keep the ordinary native fallback for clipped field captions and button labels.
        var tooltip = model.exit().tooltip();
        if (tooltip == null) return model;
        for (var command : drawing.commands()) {
            if (command instanceof DrawCommand.Hit hit && hit.rect().y() >= FontSize.TITLE.pixels() && hit.hint() != null
                    && tooltip.equals(scope.resolve().apply(hit.hint()))) return model;
        }
        nativeForm(owner, "clipped label");
        return null;
    }

    /** Whether scrolling removes the plate or another part that a hidden widget draws. */
    private boolean scrollsAway(Player viewer, FormPage<?> root, Drawing<?> drawing) {
        return presenter instanceof PanelDelivery delivery && delivery.skipsHiddenWidgets(viewer)
                && !FormScroll.complete(root, drawing);
    }

    /** The plate behind a long form replaces a page background, so a page that shows one keeps the native controls. */
    private boolean onSheet(String owner, Layout<?> layout) {
        if (layout.contentFill() && layout.appearance() == Layout.Appearance.PANEL && layout.backgroundImage() == null) return true;
        nativeForm(owner, "its length. A Java 26.4 client does not draw its background while scrolling");
        return false;
    }

    private static boolean retryAsBitmap(BuildScope scope, Throwable failure) {
        return scope.measure() instanceof TextMeasure.Curves &&
                (failure instanceof LayoutRenderer.FormSize || failure instanceof LayoutRenderer.Failure known &&
                        ("curve".equals(known.kind()) || "size".equals(known.kind())));
    }

    private static String heightMessage(String owner, FormPage.Overflow overflow) {
        var key = overflow.oversizedHeaderHeight() == 0 ? FrameworkKeys.UI_FORM_HEIGHT : FrameworkKeys.UI_FORM_BOTH_HEIGHTS;
        String message = FrameworkMessages.plain(key, Arg.string("owner",owner),
                Arg.string("actual",Long.toString(overflow.actual())),Arg.string("limit",Integer.toString(overflow.limit())),
                Arg.string("header",Integer.toString(overflow.oversizedHeaderHeight())),
                Arg.string("header_limit",Integer.toString(Layout.contentHeight())));
        return message.equals(key.toString()) ? "Using native form for "+owner+" due to "+overflow.getMessage() : message;
    }

    private void nativeForm(String owner, String reason) {
        if (reported.add(new Warning(owner, "native/" + reason))) logger.fine("Using native form for "+owner+" due to "+reason);
    }

    private void present(Player viewer, DialogModel model, DialogTicket ticket, UiIntent<?> content, FormPanel panel) {
        if (content instanceof Choice<?> choice) ticket.detailLines(choice.detailLines());
        if (panel != null) presentForm(viewer, panel.model(), ticket, panel.band());
        else if (presenter instanceof DialogPresenter.Capture capture) {
            capture.present(viewer, PaperDialogPresenter.plain(model, ticket), ticket, content);
        }
        else if (presenter instanceof PanelDelivery delivery && !(content instanceof Form)
                && (model.theme()!=null || DialogMapper.unwrap(content) instanceof Confirm || content instanceof Notice)) {
            delivery.show(viewer,model,ticket,() -> layoutScope(
                    model.theme()==null ? delivery.formTheme() : delivery.resolve(model.theme()),viewer,true));
        } else { presenter.show(viewer, model, ticket); }
    }

    @Override public Key id() { return Key.key("ultitools", "dialog"); }
    @Override public int priority() { return 100; }

    @Override
    public boolean supports(UiIntent<?> intent, Player viewer) {
        return switch (DialogMapper.unwrap(intent)) {
            case Notice ignored -> true;
            case Confirm ignored -> true;
            case Choice<?> ignored -> true;
            case Form form -> form.inputs().stream().filter(SliderInput.class::isInstance)
                    .map(SliderInput.class::cast).allMatch(DialogBackend::representable);
            case Grid ignored -> false;
            case Layout<?> ignored -> true;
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

    /**
     * Renders and checks a dialog while the previous screen is still open. Null if the viewer cannot see one now,
     * which {@link #open(UiSession, BackendCallbacks, DialogModel)} reports.
     * @throws RuntimeException if the dialog can never be shown, for example a {@link DialogTextLimit}
     * @since 7.18.0
     */
    public @Nullable DialogModel preflight(UiSession<?> session) {
        Player viewer = session.viewer();
        if (!viewer.isOnline() || viewer.isDead()) return null;
        return checked(mapper.map(session.intent(), viewer, ESCAPE_CLOSES));
    }

    /** As {@link #preflight(UiSession)}, for one frame of a page session.
     * @since 7.18.0 */
    public DialogModel preflight(UiSession<?> session, UiIntent<?> content, DialogMapper.Retry retry,
                                 UiPage.Labels labels, Theme inherited) {
        Player viewer = session.viewer();
        // Prefilled multiline inputs need draft validation, but that alone does not opt into page navigation.
        boolean standalone = content instanceof Form form && !form.hasRules() && content == session.intent(); // NOPMD - identity distinguishes a standalone form
        return checked(standalone ? mapper.standalone((Form) content, viewer, retry)
                : mapper.page(content, viewer, waiting(session, content), retry, labels).inherit(inherited));
    }

    /** Checks the text that a prepared layout will send.
     * @since 7.18.0 */
    public void check(Prepared<?> frame) {
        boolean form = frame.layout.root() instanceof FormPage<?>;
        if (frame.page != null && !form) {
            DialogTextLimit.check(frame.page);
            return;
        }
        checked(frame.model);
        if (frame.drawing == null || !(presenter instanceof DialogPresenter.Capture)) return;
        // Non-form captures stop at the drawing, before hints become Paper hover events.
        for (var command : frame.drawing.commands()) {
            if (command instanceof DrawCommand.Hit hit && hit.hint() != null)
                DialogTextLimit.component(frame.scope.resolve().apply(hit.hint()));
        }
    }

    private static DialogModel checked(DialogModel model) {
        DialogTextLimit.check(model, model.title());
        return model;
    }

    private static boolean waiting(UiSession<?> session, UiIntent<?> content) {
        return content instanceof Notice && content == session.intent(); // NOPMD - the session owns one distinct waiting notice
    }

    @Override
    public <R> void open(UiSession<R> session, BackendCallbacks<R> callbacks) {
        open(session, callbacks, null);
    }

    /** Opens the result of {@link #preflight(UiSession)}, or renders the dialog now if there is none.
     * @since 7.18.0 */
    public <R> void open(UiSession<R> session, BackendCallbacks<R> callbacks, @Nullable DialogModel prepared) {
        Player viewer = session.viewer();
        boolean online = viewer.isOnline();
        if (!online || viewer.isDead()) {
            if (online) { callbacks.interrupted(CloseCause.OPEN_REFUSED); } else { callbacks.closed(CloseReason.DISCONNECTED); }
            return;
        }
        DialogModel model = prepared == null ? checked(mapper.map(session.intent(), viewer, ESCAPE_CLOSES)) : prepared;
        String owner = ownerNames.apply(session);
        var panel = formPanel(owner, session.intent(), viewer, model, null);
        DialogTicket ticket = new DialogTicket(session, callbacks, answers, logger, owner,
                panel == null ? null : panel.model(), () -> notifyViewer(viewer, UiPage.Labels.DEFAULT.error()));
        PlayerInventoryPreparation.beforeShow(viewer);
        install(session, ticket, callbacks, null, () -> present(viewer, model, ticket, session.intent(), panel));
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
        page(session, content, exit, answer, callbacks, retry, labels, null);
    }

    public Theme defaultTheme() {
        return presenter instanceof PanelDelivery delivery ? delivery.componentTheme() : Theme.LIGHT;
    }

    public <A> void page(UiSession<?> session, UiIntent<A> content, AtomicReference<Runnable> exit,
                         Consumer<? super A> answer, BackendCallbacks<?> callbacks, DialogMapper.Retry retry,
                         UiPage.Labels labels, Theme inherited) {
        showPage(session, content, exit, answer, callbacks, retry, labels,
                preflight(session, content, retry, labels, inherited));
    }

    /** Presents the result of {@link #preflight(UiSession, UiIntent, DialogMapper.Retry, UiPage.Labels, Theme)}.
     * @since 7.18.0 */
    public <A> void showPage(UiSession<?> session, UiIntent<A> content, AtomicReference<Runnable> exit,
                             Consumer<? super A> answer, BackendCallbacks<?> callbacks, DialogMapper.Retry retry,
                             UiPage.Labels labels, DialogModel model) {
        Player viewer = session.viewer();
        LongSupplier clock = viewer.getServer() instanceof DialogPresenter.TestServer test ? test::dialogNanos : nanoTime;
        boolean waiting = waiting(session, content);
        String owner = ownerNames.apply(session);
        var panel = formPanel(owner, content, viewer, model, retry);
        DialogTicket ticket = new DialogTicket(viewer.getUniqueId(), owner, logger, exit, (role, response) -> {
            if (waiting) { return; }
            DialogTicket.report(() -> answers.read(content, role, response, owner, panel == null ? model : panel.model()),
                    callbacks, answer, () -> notifyViewer(viewer, labels.error()));
        }, callbacks::interrupted, !waiting && session.wasShown() ? clock : null);
        install(session, ticket, callbacks, null, () -> present(viewer, model, ticket, content, panel));
    }

    private void install(UiSession<?> session, DialogTicket ticket, BackendCallbacks<?> callbacks,
                         Prepared<?> frame, Runnable sendDialog) {
        if (!session.isOpen()) { ticket.invalidate(); return; }
        ticket.inheritExit(tickets.get(session));
        try {
            PanelDelivery.renderFor(presenter, ticket.ownerName(), () -> {
                sendDialog.run();
                return null;
            });
        } catch (Throwable failure) {
            ticket.invalidate();
            throw failure;
        }
        DialogTicket previous = tickets.put(session, ticket);
        if (previous != null) { previous.transferTo(ticket); retire(session, previous); }
        activeFrames.put(session.viewer().getUniqueId(), frame == null
                ? new Active(session, ticket, null, null)
                : new Active(session, ticket, frame.hits, frame.layout.title()));
        ticket.shown();
        // A close can win while the presenter is sending the first frame. Retire the
        // installed frame here so the queued close cannot dismiss it a second time.
        if (!session.isOpen()) { close(session); return; }
        callbacks.shown();
    }

    /** End the repeat chain before a pending action can produce another page. */
    public void pending(UiSession<?> session) {
        DialogTicket ticket = tickets.get(session);
        if (ticket == null) return;
        ticket.stopRepeats();
        // Leave remains available while the action is pending. No target inherits stability.
        activeFrames.computeIfPresent(session.viewer().getUniqueId(), (id, active) ->
                active.ticket == ticket ? new Active(session, ticket, null, null) : active);
    }

    private boolean retire(UiSession<?> session, DialogTicket ticket) {
        activeFrames.computeIfPresent(session.viewer().getUniqueId(), (id, active) -> active.ticket == ticket ? null : active);
        return ticket.invalidate();
    }

    /** @since 7.15.0 */
    @ApiStatus.Internal
    public record Prepared<A>(Layout<A> layout, BuildScope scope, Drawing<A> drawing, LayoutHits hits,
                              DialogModel model, PanelLayout.Page page, List<A> controls) {
        public Prepared(Layout<A> layout, BuildScope scope, Drawing<A> drawing, LayoutHits hits,
                        DialogModel model, PanelLayout.Page page) {
            this(layout, scope, drawing, hits, model, page, List.of());
        }
    }

    /** Preflight before any send. An absent drawing asks the session to choose its ordinary intent.
     * @since 7.15.0 */
    public <A> Prepared<A> prepare(UiSession<?> session, Layout<A> layout, UiPage.Labels labels) {
        return prepare(session, layout, labels, null);
    }

    /** @since 7.15.0 */
    public <A> Prepared<A> prepare(UiSession<?> session, Layout<A> layout, UiPage.Labels labels, DialogMapper.Retry retry) {
        return prepare(session,layout,labels,retry,true);
    }

    private <A> Prepared<A> prepare(UiSession<?> session, Layout<A> original, UiPage.Labels labels,
                                     DialogMapper.Retry retry, boolean smooth) {
        Player viewer = session.viewer();
        if (presenter instanceof PanelDelivery delivery) delivery.markUsed();
        boolean packed = presenter instanceof DialogPresenter.Capture capture && !capture.withoutPanelPack(viewer)
                || presenter instanceof PanelDelivery delivery && delivery.ready(viewer);
        var layout = original;
        String owner = ownerNames.apply(session);
        if (packed) {
            try {
                layout = displayLayout(original, retry);
                var scope = packedScope(layoutScope(layout.theme(), viewer, smooth));
                var root = layout.root() instanceof FormPage<A> form ? form : null;
                var result = preparePacked(session, viewer, original, layout, root, scope, labels, retry, owner);
                if (result != null) return result;
            } catch (LayoutFonts.Unmeasurable unsupported) {
                report(owner, "text", "Using plain layout for unmeasurable text.");
            } catch (RuntimeException | LinkageError failure) {
                reportLayout(owner, failure);
            }
        }
        return preparePlain(layout, viewer, retry, labels, owner);
    }

    private void reportLayout(String owner, Throwable failure) {
        if (failure instanceof FormPage.Overflow overflow)
            report(owner, "layout/height", heightMessage(owner, overflow));
        else if (failure instanceof LayoutRenderer.FormSize size)
            report(owner, "layout/size", "Using plain layout. " + size.getMessage());
        else report(owner, failureSite("layout", failure), "Using plain layout. " + failure);
    }

    private <A> Prepared<A> preparePlain(Layout<A> layout, Player viewer, DialogMapper.Retry retry,
                                         UiPage.Labels labels, String owner) {
        var scope = layoutScope(layout.theme(), viewer, false);
        var plain = new PlainMeasure(scope.measure());
        var text = BuildScope.of(scope.theme(),scope.width(),scope.locale(),plain,scope.resolve());
        if (layout.root() instanceof FormPage<A> root && (layout.fallback() == null || retry != null && retry.error() != null)) {
            var values = retry == null ? new DialogMapper.Retry(null,null,root)
                    : new DialogMapper.Retry(retry.values(),retry.error(),root);
            var base = mapper.page(root.form(),viewer,false,values,labels);
            var actions = new ArrayList<A>();
            var model = LayoutFallback.form(root,base,text,actions, failure -> reportLayout(owner, failure));
            return new Prepared<>(layout,text,null,null,model,null,List.copyOf(actions));
        }
        return new Prepared<>(layout,text,null,null,null,null);
    }

    private record PlainMeasure(TextMeasure exact) implements TextMeasure {
        private static final java.util.regex.Pattern GRAPHEME = java.util.regex.Pattern.compile("\\X");

        @Override public int width(List<DrawCommand.Run> line, FontSize size) {
            try { return exact.width(line, size); }
            catch (LayoutFonts.Unmeasurable unsupported) {
                return line.stream().mapToInt(r -> r.text().codePointCount(0, r.text().length())).sum() * (size.pixels() + 1);
            }
        }

        @Override public int wrappedWidth(List<DrawCommand.Run> line, FontSize size, int limit) {
            try { return exact.width(line, size); }
            catch (LayoutFonts.Unmeasurable unsupported) {
                var text = new StringBuilder();
                for (var run : line) text.append(run.text());
                var chars = GRAPHEME.matcher(text);
                int count = 0;
                while (chars.find()) count++;
                return count * Math.min(size.pixels() + 1, limit);
            }
        }
    }

    private static BuildScope packedScope(BuildScope scope) {
        return BuildScope.of(scope.theme(),scope.width(),scope.locale(),scope.measure(),
                text -> drawable(scope.resolve().apply(text)));
    }

    private static Component drawable(Component text) {
        if (text.hasDecoration(net.kyori.adventure.text.format.TextDecoration.ITALIC)
                || text.hasDecoration(net.kyori.adventure.text.format.TextDecoration.UNDERLINED)
                || text.hasDecoration(net.kyori.adventure.text.format.TextDecoration.STRIKETHROUGH))
            throw new LayoutFonts.Unmeasurable();
        text.children().forEach(DialogBackend::drawable);
        return text;
    }

    private <A> Layout<A> displayLayout(Layout<A> original, DialogMapper.Retry retry) {
        var layout = original;
        if (original.explicitTheme() != null) {
            var resolved = presenter instanceof PanelDelivery delivery
                    ? delivery.resolve(original.theme()) : original.theme().resolve(null);
            if (!resolved.equals(original.theme())) layout = original.toBuilder().theme(resolved).build();
        } else {
            var defaults = defaultTheme();
            if (!Theme.LIGHT.equals(defaults)) layout = original.toBuilder().theme(defaults).build();
        }
        if (original.root() instanceof FormPage<A> form && retry != null && retry.error() != null) {
            return layout.toBuilder().root(form.withError(retry.error())).build();
        }
        return layout;
    }

    private BuildScope layoutScope(Theme theme, Player viewer, boolean smooth) {
        TextMeasure measure = smooth && presenter instanceof PanelDelivery panels && panels.curves(viewer)
                ? LayoutFonts.CURVES : LayoutFonts.INSTANCE;
        var locale = messages instanceof ModuleMessages catalog ? catalog.resolvedLocale(viewer) : viewer.locale();
        Function<Text,Component> resolve = messages instanceof ModuleMessages
                ? text -> messages.render(text, locale) : text -> messages.render(text, viewer);
        return BuildScope.of(theme, Layout.contentWidth(), locale, measure, resolve);
    }

    private <A> Prepared<A> preparePacked(UiSession<?> session, Player viewer, Layout<A> original,
                                          Layout<A> layout, FormPage<A> root, BuildScope scope,
                                          UiPage.Labels labels, DialogMapper.Retry retry, String owner) {
        var drawing = Drawing.layout(layout, scope.locale(), scope.measure(), scope.resolve());
        boolean sheet = false;
        if (root != null) {
            root.checkDrawing(drawing);
            sheet = scrollsAway(viewer, root, drawing);
            if (sheet) {
                if (!onSheet(owner, layout)) return null;
                layout = layout.toBuilder().root(root.withFilledTracks()).build();
                root = (FormPage<A>) layout.root();
                drawing = Drawing.layout(layout, scope.locale(), scope.measure(), scope.resolve());
            }
        }
        var hits = hitMap(session, viewer, layout, drawing);
        var model = mapper.page(Notice.builder(layout.title()).build(), viewer, true, null, labels);
        var frame = new Prepared<>(layout, scope, drawing, hits, model, null);
        if (presenter instanceof DialogPresenter.Capture && root == null) return frame;
        try {
            var form = root;
            boolean full = sheet;
            return PanelDelivery.renderFor(presenter,owner,() -> compilePage(session, viewer, frame, form, labels, retry, owner, full));
        } catch (RuntimeException | LinkageError failure) {
            if (failure instanceof LayoutRenderer.Failure known) {
                // Rebuild the drawing and its hit map together, before sending anything.
                if (retryAsBitmap(scope, known))
                    return prepare(session,original,labels,retry,false);
                report(owner, failureSite("renderer/" + known.kind(), known), "Using plain layout. " + known.getMessage());
            } else {
                String type = failure.getClass().getName();
                String detail = type + ": " + failure.getMessage();
                report(owner, failureSite("compile", failure), "Using plain layout. " + detail);
            }
        }
        return null;
    }

    /** Run the initial form preflight without a session or a Paper registry. Used by the test kit.
     * @since 7.15.0 */
    @ApiStatus.Internal
    public static <A> void checkFormLayout(Layout<A> layout, Drawing<A> drawing, BuildScope scope) {
        if (!(layout.root() instanceof FormPage<A> root)) return;
        root.checkDrawing(drawing);
        var hits = LayoutHits.of(drawing, Math.ceilDiv(drawing.height(), 9), null);
        var renderer = new LayoutRenderer(LayoutFonts.INSTANCE, LayoutSprites.INSTANCE);
        var leave = new DialogModel.Button(scope.resolve().apply(UiPage.Labels.DEFAULT.leave()), null, new ButtonRole.Cancel());
        var page = renderer.compile(layout, drawing, hits, scope, leave.label(), ignored -> {});
        var form = root.form();
        var submit = new DialogModel.Button(scope.resolve().apply(form.submit()), null, new ButtonRole.Submit());
        var plain = new DialogModel(scope.resolve().apply(form.title()), List.of(),
                DialogMapper.inputs(form, null, scope.resolve()), List.of(submit), leave, DialogModel.Kind.MULTI_ACTION, true);
        PanelPresenter.checkFormText(plain);
        FormPageInputs.packed(plain, page, leave, layout.controlTheme(), root, scope, renderer, new ArrayList<>());
    }

    private <A> Prepared<A> compilePage(UiSession<?> session, Player viewer, Prepared<A> frame,
                                        FormPage<A> root, UiPage.Labels labels, DialogMapper.Retry retry, String owner,
                                        boolean sheet) {
        var layout = frame.layout();
        var drawing = frame.drawing();
        var hits = frame.hits();
        var scope = frame.scope();
        var model = frame.model();
        var images = presenter instanceof PanelDelivery delivery
                ? delivery.imageFrame(viewer, UiRuntime.ownerToken(session)) : null;
        var renderer = new LayoutRenderer(LayoutFonts.INSTANCE, LayoutSprites.INSTANCE,
                presenter instanceof PanelDelivery panels && panels.motion().enabled(), images);
        if (sheet) renderer.onSheet();
        var page = renderer.compile(layout, drawing, hits, scope, model.buttons().getFirst().label(),
                message -> report(owner, message.startsWith("Icon") ? "alignment" : "large", message));
        var controls = new ArrayList<A>();
        if (root != null) {
            var plain = mapper.page(root.form(), viewer, false, retry, labels);
            PanelPresenter.checkFormText(plain);
            model = FormPageInputs.packed(plain,
                page, model.buttons().getFirst(), layout.controlTheme(), root, scope, renderer, controls);
        }
        return new Prepared<>(layout, scope, drawing, hits, model, page, List.copyOf(controls));
    }

    private LayoutHits hitMap(UiSession<?> session, Player viewer, Layout<?> layout, Drawing<?> drawing) {
        var prior = activeFrames.get(viewer.getUniqueId());
        int rows = Math.max(1,(drawing.height()+8)/9);
        return LayoutHits.of(drawing, rows, prior != null && prior.session == session ? prior.hits : null);
    }

    // Keep the structural path, without the row number or the observed dimensions.
    private static String failureSite(String stage, Throwable failure) {
        String message = Objects.toString(failure.getMessage(), "");
        return stage + "/" + location(message) + "/" + failure.getClass().getName();
    }

    private static String location(String message) {
        int end = message.indexOf(' ');
        String first = end < 0 ? message : message.substring(0, end);
        String part = first.endsWith(":") ? first.substring(0, first.length() - 1) : first;
        for (var field : FormPart.values()) if (part.equals(field.name())) return part;
        for (var slot : LayoutPart.values()) if (part.equals(slot.name())) return part;
        if (first.startsWith("root/") || first.startsWith("title/") || first.startsWith("footer/")) {
            return first.replaceAll("\\[[0-9]+\\]|:[0-9]+", "");
        }
        return "page";
    }

    private void report(String owner, String kind, String message) {
        if (reported.add(new Warning(owner, kind))) logger.warning("Layout for " + owner + ". " + message);
    }

    /** @since 7.15.0 */
    public <A> void layout(UiSession<?> session, Prepared<A> frame, AtomicReference<Runnable> exit,
                           Consumer<? super A> answer, BackendCallbacks<?> callbacks) {
        layout(session, frame, exit, answer, callbacks, null);
    }

    /** @since 7.15.0 */
    public <A> void layout(UiSession<?> session, Prepared<A> frame, AtomicReference<Runnable> exit,
                           Consumer<? super A> answer, BackendCallbacks<?> callbacks, Consumer<FormResponse> submit) {
        layout(session, frame, exit, answer, callbacks, submit, (button,values) -> answer.accept(frame.controls.get(button.index())));
    }

    public <A> void layout(UiSession<?> session, Prepared<A> frame, AtomicReference<Runnable> exit,
                           Consumer<? super A> answer, BackendCallbacks<?> callbacks, Consumer<FormResponse> submit,
                           java.util.function.BiConsumer<ButtonRole.Control,FormResponse> control) {
        Player viewer = session.viewer();
        LongSupplier clock = viewer.getServer() instanceof DialogPresenter.TestServer test ? test::dialogNanos : nanoTime;
        var ticket = new DialogTicket(viewer.getUniqueId(), ownerNames.apply(session), logger, exit,
                (role, response) -> {
                    if (role instanceof ButtonRole.Pick pick) answer.accept(frame.drawing == null
                            ? frame.controls.get(pick.index()) : frame.drawing.actions().get(pick.index()));
                    else if (role instanceof ButtonRole.Control button) {
                        // Discard buttons bypass the draft queue and deliver only their fixed action.
                        answer.accept(frame.controls.get(button.index()));
                    } else if (submit != null && frame.layout.root() instanceof FormPage<?> root) {
                        var result = answers.read(root.form(), role, response, ownerNames.apply(session), frame.model);
                        if (result.isCompleted()) submit.accept((FormResponse) result.value());
                        else callbacks.closed(CloseReason.PLAYER);
                    }
                },
                callbacks::interrupted, session.wasShown() ? clock : null);
        if (frame.hits != null) ticket.layout(frame.hits, submit != null);
        if (!frame.controls.isEmpty() && frame.layout.root() instanceof FormPage<?> root) {
            ticket.controls(tickets.get(session), root.form(), frame.model.buttons(),
                    button -> root.discardsEdits(button.key()),
                    new DialogTicket.DraftHandlers(
                            response -> answers.draft(root.form(), response, ticket.ownerName(), frame.model),
                            (button, result) -> {
                                if (result.isCompleted()) control.accept(button, (FormResponse) result.value());
                                else callbacks.closed(CloseReason.PLAYER);
                            }));
        }
        install(session, ticket, callbacks, frame.hits == null ? null : frame, () -> presentFrame(session, frame, viewer, ticket, submit != null));
    }

    private void presentForm(Player viewer, DialogModel model, DialogTicket ticket, int band) {
        if (presenter instanceof PanelDelivery delivery) {
            delivery.stopDecorations(viewer);
            if (model.inputs().stream().anyMatch(i -> i instanceof DialogModel.Text || i instanceof DialogModel.Range))
                ticket.releaseOnClose(delivery.controls(viewer, band));
        }
        new PaperDialogPresenter().showFormPage(viewer, model, ticket);
    }

    private <A> void presentFrame(UiSession<?> session, Prepared<A> frame, Player viewer,
                                  DialogTicket ticket, boolean form) {
        if (frame.drawing == null && frame.layout.root() instanceof FormPage<?> plain)
            present(viewer,frame.model,ticket,plain.form(),null);
        else if (presenter instanceof DialogPresenter.Capture capture) {
            capture.presentLayout(viewer, frame.model, ticket, frame.layout, frame.drawing, frame.scope);
        } else if (form && frame.layout.root() instanceof FormPage<?> root)
            presentForm(viewer, frame.model, ticket, root.band(frame.layout.theme()));
        else if (presenter instanceof PanelDelivery delivery) {
            var prior = activeFrames.get(viewer.getUniqueId());
            boolean same = prior != null && prior.session == session && Objects.equals(prior.title, frame.layout.title());
            new PaperDialogPresenter().showPanel(viewer, frame.page, ticket, delivery.motion(),
                    frame.layout.veil(frame.hits.rows()) ? frame.hits.rows() : 0, same ? java.time.Duration.ZERO : frame.layout.fadeIn(), frame.layout.controlTheme().background());
        } else new PaperDialogPresenter().showPanel(viewer, frame.page, ticket);
    }

    /** @since 7.15.0 */
    public void click(PlayerCustomClickEvent event) {
        if (!LayoutHits.KEY.equals(event.getIdentifier())
                || !(event.getCommonConnection() instanceof PlayerGameConnection connection)) return;
        Player player = connection.getPlayer();
        var active = activeFrames.get(player.getUniqueId());
        if (stale(active, player, connection)) return;
        var response = event.getDialogResponseView();
        String token = response == null ? null : response.getText("u");
        if (token == null || token.length() > 30) return;
        ButtonRole role = active.ticket.button(token);
        if (role != null) {
            active.ticket.accept(role, response, player);
        } else if (active.hits == null) {
            active.ticket.turn(token);
        } else {
            Integer id = active.hits.actions().get(token);
            if (id != null) active.ticket.accept(new ButtonRole.Pick(id), null, player);
        }
    }

    private boolean stale(Active active, Player player, PlayerGameConnection connection) {
        return active == null || active.session.viewer() != player || player.getConnection() != connection
                || !active.session.isOpen() || tickets.get(active.session) != active.ticket || !active.ticket.showing();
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

    /** Uses a separate diagnostic for logging while preserving the refusal text.
     * @since 7.16.0 */
    @ApiStatus.Experimental
    public void replyToRefusal(Player viewer, Throwable failure, java.util.function.UnaryOperator<Throwable> diagnostic) {
        Refusals.reply(() -> messages, viewer, failure, diagnostic);
    }

    /** Keep one not-yet-rendered frame per viewer, including a page awaiting its first display. */
    @ApiStatus.Internal
    public boolean defer(UiSession<?> session, Consumer<Runnable> dispatch, Runnable render, Consumer<CloseCause> interrupt) {
        return presenter instanceof PanelDelivery delivery && delivery.defer(session, dispatch, render, interrupt);
    }

    /** Reports game-driven dismissal on the server thread. */
    public void interrupt(Player player) { interrupt(player, CloseCause.OTHER); }

    /** Reports a game interruption for visible dialogs and frames waiting for a pack reply. */
    public void interrupt(Player player, CloseCause cause) {
        if (presenter instanceof PanelDelivery delivery) delivery.interrupt(player, cause);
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
        if (presenter instanceof PanelDelivery delivery) delivery.forget(session);
        DialogTicket ticket = tickets.remove(session);
        if (ticket != null && retire(session, ticket) && session.viewer().isOnline()) {
            presenter.dismiss(session.viewer());
        }
    }
}
