package com.ultikits.ultitools.testkit.ui;

import com.ultikits.ultitools.ui.*;
import com.ultikits.ultitools.ui.dialog.*;
import com.ultikits.ultitools.ui.layout.BuildScope;
import com.ultikits.ultitools.ui.layout.Drawing;
import com.ultikits.ultitools.ui.layout.FormPage;
import io.papermc.paper.dialog.DialogResponseView;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import net.kyori.adventure.nbt.api.BinaryTagHolder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;

/**
 * In-process test parameter for server-side dialogs. Displayed strings in Shown are plain text without styling. Advance TestTime between actions and for
 * timeouts. For example, allow time to read a new page or retry with time.advance(Duration.ofSeconds(1)). Use PlayerMock.setHealth(0) for death. This cannot verify client rendering.
 * @since 7.15.0
 */
@ApiStatus.Experimental
public final class TestDialogs {
    private final Map<UUID, Frame> frames = new ConcurrentHashMap<>();

    private final Map<UUID, Boolean> packs = new ConcurrentHashMap<>();
    private volatile boolean defaultPack = true;

    /** Selects panel pack availability for this player on subsequent layout renders.
     * The framework selects the fallback when false. The default is true.
     * @since 7.16.0 */
    @ApiStatus.Experimental
    public void panelPack(Player player, boolean available) {
        packs.put(player.getUniqueId(), available);
    }

    /** Sets availability for all players, clearing individual overrides.
     * @since 7.16.0 */
    @ApiStatus.Experimental
    public void panelPack(boolean available) {
        defaultPack = available;
        packs.clear();
    }

    /** @since 7.15.0 */
    @ApiStatus.Internal @ApiStatus.Experimental
    public TestDialogs() {}

    private record Frame(DialogTicket ticket, UiIntent<?> content, DialogModel model, TestLayout<?> layout, String title, boolean noTitle) {}
    private static String plain(Component text) { return PlainTextComponentSerializer.plainText().serialize(text); }

    /** @since 7.15.0 */
    @ApiStatus.Internal @ApiStatus.Experimental
    public DialogPresenter presenter() {
        return new DialogPresenter.Capture() {
            @Override public boolean withoutPanelPack(Player viewer) {
                return !packs.getOrDefault(viewer.getUniqueId(), defaultPack);
            }
            @Override public void present(Player viewer, DialogModel model, DialogTicket ticket, UiIntent<?> content) {
                frames.put(viewer.getUniqueId(), new Frame(ticket, content, model, null, plain(model.title()), false));
            }
            @Override public void presentLayout(Player viewer, DialogModel model, DialogTicket ticket,
                                                Layout<?> layout, Drawing<?> drawing, BuildScope scope) {
                UiIntent<?> content = layout.root() instanceof FormPage<?> page ? page.form() : layout;
                frames.put(viewer.getUniqueId(), new Frame(ticket, content, model, new TestLayout<>(drawing, scope, TestLayout.background(layout)),
                        scope.plain(layout.title()), layout.noTitle()));
            }
            @Override public void show(Player viewer, DialogModel model, DialogTicket ticket) {
                throw new IllegalStateException("Missing dialog intent");
            }
            @Override public void dismiss(Player viewer) { frames.remove(viewer.getUniqueId()); }
        };
    }

    private Optional<Frame> frame(Player player) {
        return Optional.ofNullable(frames.computeIfPresent(player.getUniqueId(),
                (id, frame) -> frame.ticket.showing() ? frame : null));
    }

    /** Returns the last visible dialog, including a pending action's waiting screen.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public Optional<Shown> current(Player player) { return frame(player).map(Shown::new); }

    /** Simulates the viewer dismissing the dialog without an answer.
     * For a standalone Yes-first confirmation, simulate Escape with
     * {@code click(player, false)} instead. Escape selects No on that dialog as of 7.16.0.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public void close(Player player) {
        frame(player).orElseThrow().ticket.accept(new ButtonRole.Cancel(), null, player);
    }

    /** Selects a choice value, a Boolean confirmation answer or Ack.ACK.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public void click(Player player, Object value) {
        Frame frame = frame(player).orElseThrow();
        ButtonRole role = switch (DialogMapper.unwrap(frame.content)) {
            case Choice<?> choice -> new ButtonRole.Pick(index(choice.options(), value));
            case Confirm _ when value instanceof Boolean yes -> yes ? new ButtonRole.Yes() : new ButtonRole.No();
            case Notice _ when value == Ack.ACK -> new ButtonRole.Ack();
            default -> throw new IllegalArgumentException("Invalid dialog action");
        };
        if (frame.model.buttons().stream().noneMatch(button -> button.role().equals(role))) {
            throw new IllegalStateException("Button unavailable");
        }
        frame.ticket.accept(role, null, player);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public Optional<TestLayout<?>> layout(Player player) { return frame(player).map(Frame::layout); }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public void clickName(Player player, String name) { clickLayout(player, name, false); }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public void clickKey(Player player, String key) { clickLayout(player, key, true); }

    private void clickLayout(Player player, String value, boolean byKey) {
        var current = frame(player).orElseThrow();
        Objects.requireNonNull(value);
        if (byKey && formButton(current, value).isPresent() && (current.layout == null
                || current.layout.targets().stream().noneMatch(target -> value.equals(target.key())))) {
            throw new IllegalArgumentException("Form button " + value + " requires field values. Use clickKey(player, key, values).");
        }
        if (current.layout != null) {
            current.ticket.accept(new ButtonRole.Pick(current.layout.actionId(value, byKey)), null, player);
            return;
        }
        var matches = buttons(current.model).filter(button -> value.equals(byKey
                ? key(current, button.role()) : label(button))).toList();
        if (matches.size() != 1) {
            throw new IllegalArgumentException((matches.isEmpty() ? "No visible button with " : "Ambiguous button ")
                    + (byKey ? "key " : "name ") + value);
        }
        current.ticket.accept(matches.getFirst().role(), null, player);
    }

    private static String key(Frame frame, ButtonRole role) {
        return role instanceof ButtonRole.Pick(int index) && frame.content instanceof Choice<?> choice
                && choice.options().get(index).value() instanceof LayoutFallback.Selection<?> item ? item.key() : null;
    }

    private static Stream<DialogModel.Button> buttons(DialogModel model) {
        return Stream.concat(model.buttons().stream(), Stream.ofNullable(model.exit()));
    }

    private static String label(DialogModel.Button button) {
        return plain(PaperDialogPresenter.label(button.label(), button.detail()));
    }

    private static int index(List<? extends ChoiceOption<?>> options, Object value) {
        for (int i = 0; i < options.size(); i++) {
            Object option = options.get(i).value();
            if (option instanceof LayoutFallback.Selection<?> item) { option = item.action(); }
            if (option != null && option.equals(value)) { return i; }
        }
        throw new IllegalArgumentException("Unknown choice");
    }

    /** Supplies all fields by author key, using String, Boolean, Double or the choice value.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public void submit(Player player, Map<String, ?> values) {
        respond(player, frame(player).orElseThrow(), new ButtonRole.Submit(), values);
    }

    /** Clicks a button below the inputs by its declared key in either presentation, with all current field values.
     * For example {@code dialogs.clickKey(player, "add", Map.of("gift", true))}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public void clickKey(Player player, String key, Map<String, ?> values) {
        var frame = frame(player).orElseThrow();
        var role = formButton(frame, key).orElseThrow(() -> new IllegalArgumentException("No form button with key " + key));
        respond(player, frame, role, values);
    }

    private static Optional<ButtonRole> formButton(Frame frame, String key) {
        return frame.model.buttons().stream().map(DialogModel.Button::role)
                .filter(r -> r instanceof ButtonRole.Control control && control.key().equals(key)).findFirst();
    }

    private static void respond(Player player, Frame frame, ButtonRole role, Map<String, ?> values) {
        if (!(frame.content instanceof Form form) || values.size() != form.inputs().size()) {
            throw new IllegalArgumentException("Expected one value per form field");
        }
        Map<FormInput<?>, Object> answers = new IdentityHashMap<>();
        for (var input : form.inputs()) { answers.put(input, Objects.requireNonNull(values.get(input.key()), input.key())); }
        FormResponse checked = FormResponse.of(form, answers);
        Map<String, Object> wire = new HashMap<>();
        for (int i = 0; i < form.inputs().size(); i++) {
            var field = form.inputs().get(i);
            Object value = checked.get(field);
            var input = frame.model.inputs().get(i);
            if (field instanceof ToggleInput && input instanceof DialogModel.Single) value = value.toString();
            wire.put(input.key(), field instanceof ChoiceInput<?> choice
                    ? Integer.toString(index(choice.options(), value)) : value);
        }
        var response = new DialogResponseView() {
            @Override public BinaryTagHolder payload() { throw new UnsupportedOperationException(); }
            @Override public String getText(String key) { return (String) wire.get(key); }
            @Override public Boolean getBoolean(String key) { return (Boolean) wire.get(key); }
            @Override public Float getFloat(String key) { return ((Double) wire.get(key)).floatValue(); }
        };
        frame.ticket.accept(role, response, player);
    }

    /** Immutable semantic snapshot.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Shown {
        final DialogModel model;
        private final String title;
        private final List<String> body;
        private final List<String> buttons;
        private final Map<String, String> labels = new LinkedHashMap<>();
        private final Map<String, Object> values = new LinkedHashMap<>();

        private Shown(Frame frame) {
            model = frame.model;
            title = frame.title;
            body = frame.layout == null ? PaperDialogPresenter.body(model).stream().map(TestDialogs::plain).toList()
                    : frame.layout.lines(!frame.noTitle);
            buttons = TestDialogs.buttons(model).map(button -> frame.layout == null
                    ? label(button) : plain(drawnText(button.label()))).toList();
            if (!(frame.content instanceof Form form)) { return; }
            Map<FormInput<?>, Object> displayed = new IdentityHashMap<>();
            for (int i = 0; i < model.inputs().size(); i++) {
                var field = form.inputs().get(i);
                var input = model.inputs().get(i);
                labels.put(field.key(), plain(input.label()));
                displayed.put(field, switch (input) {
                    case DialogModel.Text text -> text.initial();
                    case DialogModel.Toggle toggle -> toggle.initial();
                    case DialogModel.Range range -> (double) range.initial();
                    case DialogModel.Single single -> {
                        var id = single.options().stream().filter(DialogModel.Option::initial).findFirst().orElseThrow().id();
                        yield field instanceof ToggleInput ? Boolean.valueOf(id)
                                : ((ChoiceInput<?>) field).options().get(Integer.parseInt(id)).value();
                    }
                });
            }
            FormResponse snapped = FormResponse.of(form, displayed);
            for (var field : form.inputs()) { values.put(field.key(), snapped.get(field)); }
        }
        // LayoutRenderer paints a bold span twice using the same component instance. Distinct
        // spans with equal text must survive, including adjacent repeated words.
        private static Component drawnText(Component component) {
            if (component.children().isEmpty()) return component;
            Set<Component> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            return component.children(component.children().stream().filter(seen::add).map(Shown::drawnText).toList());
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public String title() { return title; }
        /** Includes status and summary before the body. Drawn pages return text lines without the heading.
         * Use {@code dialogs.layout(player).orElseThrow().lines()} for all drawn lines, including the heading.
         * @since 7.15.0 */
        @ApiStatus.Experimental public List<String> body() {
            return body;
        }
        /** Includes the exit button, if present.
         * @since 7.15.0 */
        @ApiStatus.Experimental public List<String> buttons() {
            return buttons;
        }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Map<String, String> labels() { return Collections.unmodifiableMap(labels); }
        /** Initial and retained values, with sliders snapped as in {@link FormResponse#get}.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Map<String, Object> values() { return Collections.unmodifiableMap(values); }
    }
}
