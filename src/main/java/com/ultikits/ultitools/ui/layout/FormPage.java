package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.ChoiceInput;
import com.ultikits.ultitools.ui.Form;
import com.ultikits.ultitools.ui.FormInput;
import com.ultikits.ultitools.ui.FormResponse;
import com.ultikits.ultitools.ui.ToggleInput;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.SliderInput;
import com.ultikits.ultitools.ui.TextInput;
import com.ultikits.ultitools.ui.UiIntent;
import java.util.*;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * A page root with a drawn header and one column of native inputs. Native buttons below the fields retain edits when the same {@link Form} instance is redrawn.
 * Clicking one removes input focus and scrolls long text to the end. Click the field to resume typing.
 * Edits typed after the last click cannot be recovered from its response. Navigation replaces the controls and discards unsaved edits.
 * The drawn page omits the form's body, status and summary. The ordinary form omits the
 * header and its navigation. Put essential instructions in both views.
 * Supply server-localized labels. Client-side translations can appear as keys on the drawn page.
 * An explicit fallback applies only on first display. If a validation retry cannot be drawn,
 * the original form reopens with the submitted values and error.
 * With no header or rules, both appearances fit three labeled single-line fields (33 pixels each),
 * or four toggles (five in full mode). Both appearances fit four sliders or choices.
 * Panel text fields with 2-3 allowed lines use a 38-pixel box (three visible lines).
 * Four or more use 56 pixels (five visible lines). The client wraps at the chosen width
 * and may clip the fourth or sixth visual line until you scroll manually. Its scrollbar, cursor and input font remain native.
 * Full mode supports single-line fields only.
 * Panel labels retain colors and bold weight. Full mode uses regular weight.
 * In panel mode hover Leave and in full mode hover Submit for the full text of shortened labels. In panel mode Submit follows the
 * fields inside the panel and Leave stays in the footer. Full mode keeps both in the footer.
 * A panel adds 30 pixels after the fields. At 174 pixels of scroll space, a form without a
 * header or validation scrolls when 56 + 43 per single-line field (61 or 79 for multiline) + 30 per slider, choice or
 * toggle exceeds 174. Examples include three text fields, four sliders or choices, four toggles,
 * or a toggle with one text field and two sliders.
 * At 204 pixels all supported panels fit.
 * <pre>{@code
 * var note = TextInput.builder("note", Text.plain("Note")).build();
 * var form = Form.builder(Text.plain("Order")).input(note)
 *         .required(note, Text.plain("Enter a note")).build();
 * record Save(String note) {}
 * Layout<Save> page = FormPage.of(form, r -> new Save(r.get(note)))
 *         .radius(note, 4).border(note, 0x437dbc).textColor(0x132238)
 *         .header(Node.text(Text.plain("Delivery")), 12).build();
 * }</pre>
 * @since 7.15.0
 */
@ApiStatus.Experimental
public final class FormPage<A> implements UiComponent<A> {
    private static final int LINE = 9;
    private static final int GAP = 10;
    private static final int HEIGHT = 20;
    // Vanilla Checkbox uses a 17px square and four pixels of spacing even with an empty label.
    private static final int CHECKBOX = 17;

    private static final int[] INK = {0x132238,0,0x0c443a,0x552041,0xffffff,0xd5e8ff,0xb8fada,0xffe1b8};
    private static final int[] THUMBS = {0x102a59,0x004236,0x621a34,0x351760};
    private final Map<Integer,List<Node<A>>> faces;
    private final Map<Integer,Text> labels;
    private final Map<Integer,Integer> backgrounds;
    private final Map<Integer,Integer> borders;
    private final Map<Integer,Integer> radii;
    private final Map<Integer,Integer> tracks;
    private final Map<Integer,Integer> widths;
    private final Node<A> submitFace;
    private final Node<A> leaveFace;
    private final Integer ink;
    private final Integer thumb;
    private final Map<String,Node<A>> controls;
    private final int top;
    private final Form form;
    private final Function<? super FormResponse, ? extends A> mapper;
    private final Node<A> header;
    private final int headerHeight;
    private final boolean discard;
    private final @Nullable Text error;

    @ApiStatus.Internal public Node<A> submitFace() { return submitFace; }
    @ApiStatus.Internal public Node<A> leaveFace() { return leaveFace; }
    @ApiStatus.Internal public int width(int index) {
        return widths.getOrDefault(index, form.inputs().get(index) instanceof SliderInput ? 110 : 194);
    }

    private static int nearest(int rgb, int[] colors) {
        int best = 0;
        int distance = Integer.MAX_VALUE;
        for (int i = 0; i < colors.length; i++) {
            int dr = (rgb >> 16) - (colors[i] >> 16);
            int dg = ((rgb >> 8) & 255) - ((colors[i] >> 8) & 255);
            int db = (rgb & 255) - (colors[i] & 255);
            int d = dr*dr + dg*dg + db*db;
            if (d < distance) { distance = d; best = i; }
        }
        return best;
    }

    @ApiStatus.Internal public int band(Theme theme) {
        return nearest(ink == null ? theme.text() : ink, INK)*4
                + nearest(thumb == null ? theme.accent() : thumb, THUMBS);
    }

    @ApiStatus.Internal public List<Node<A>> faces(int i) { return faces.getOrDefault(i, List.of()); }
    @ApiStatus.Internal public Text label(int i) { return labels.getOrDefault(i, form.inputs().get(i).label()); }
    @ApiStatus.Internal public int background(int i, int fallback) { return backgrounds.getOrDefault(i, fallback); }
    @ApiStatus.Internal public int border(int i, int fallback) { return borders.getOrDefault(i, fallback); }
    @ApiStatus.Internal public int radius(int i) { return radii.getOrDefault(i, 4); }
    @ApiStatus.Internal public int track(int i, int fallback) { return tracks.getOrDefault(i, fallback); }

    @ApiStatus.Internal public Map<String,Node<A>> controls() { return controls; }

    private FormPage(Builder<A> builder) {
        form = builder.form;
        controls = Collections.unmodifiableMap(new LinkedHashMap<>(builder.controls));
        if (!controls.isEmpty() && builder.appearance != Layout.Appearance.PANEL)
            throw new IllegalArgumentException("Buttons below inputs require the panel appearance");
        faces = Map.copyOf(builder.faces);
        labels = Map.copyOf(builder.labels);
        backgrounds = Map.copyOf(builder.backgrounds);
        borders = Map.copyOf(builder.borders);
        radii = Map.copyOf(builder.radii);
        tracks = Map.copyOf(builder.tracks);
        submitFace = builder.submitFace;
        leaveFace = builder.leaveFace;
        widths = Map.copyOf(builder.widths);
        ink = builder.ink;
        thumb = builder.thumb;
        mapper = builder.mapper;
        header = builder.header;
        headerHeight = builder.height;
        discard = builder.discard;
        error = null;
        top = builder.appearance == Layout.Appearance.PANEL ? FontSize.TITLE.pixels() + 4 : 0;
        checkHeader(header);
        int y = top + firstRow();
        int row = 0;
        for (var field : form.inputs()) {
            if (field instanceof TextInput text && text.maxLines() > 1 && builder.appearance == Layout.Appearance.FULL)
                throw new IllegalArgumentException("Multiline field " + field.key() + " requires the panel appearance");
            row++;
            int height = height(field);
            if (y + height > Layout.CONTENT_HEIGHT) {
                throw new IllegalArgumentException("Field " + field.key() + " (row " + row + ") needs "
                        + height + " pixels, remaining " + Math.max(0, Layout.CONTENT_HEIGHT - y));
            }
            y += height + GAP;
        }
    }

    private FormPage(FormPage<A> source, Text message) {
        top = source.top;
        form = source.form;
        controls = source.controls;
        faces = source.faces;
        labels = source.labels;
        backgrounds = source.backgrounds;
        borders = source.borders;
        radii = source.radii;
        tracks = source.tracks;
        submitFace = source.submitFace;
        leaveFace = source.leaveFace;
        widths = source.widths;
        ink = source.ink;
        thumb = source.thumb;
        mapper = source.mapper;
        header = source.header;
        headerHeight = source.headerHeight;
        discard = source.discard;
        error = Objects.requireNonNull(message);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> Builder<A> of(Form form, Function<? super FormResponse, ? extends A> mapper) {
        return new Builder<>(form, mapper);
    }

    /** The original fields and validation rules.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public Form form() { return form; }

    /** Maps an already validated answer.
     * @since 7.15.0 */
    @ApiStatus.Internal
    public A submit(FormResponse values) { return Objects.requireNonNull(mapper.apply(values), "submit action"); }

    /** Present the original form through the ordinary validating frame.
     * @since 7.15.0 */
    @ApiStatus.Internal
    public void plain(BiConsumer<Form, Consumer<FormResponse>> frame, Consumer<? super A> accept) {
        frame.accept(form, response -> accept.accept(submit(response)));
    }

    /** @since 7.15.0 */
    @ApiStatus.Internal
    public FormPage<A> withError(Text message) { return new FormPage<>(this, message); }

    private void checkHeader(Node<?> node) {
        switch (node) {
            case Node.Target<?> target -> {
                if (target.action() != null) checkNavigation();
                checkHeader(target.child());
            }
            case Node.Align<?> align -> checkHeader(align.child());
            case Node.Box<?> box -> checkHeader(box.child());
            case Node.Fill<?> fill -> checkHeader(fill.child());
            case Node.Flexible<?> flexible -> checkHeader(flexible.child());
            case Node.Flow<?> flow -> flow.children().forEach(this::checkHeader);
            case Node.Stack<?> stack -> stack.layers().forEach(at -> checkHeader(at.child()));
            case Node.NativeControl<?> _, Node.Overlay<?> _, FormPage<?> _ ->
                    throw new IllegalArgumentException("No inputs or overlays in a form header");
            default -> { /* Custom components are checked in the final drawing. */ }
        }
    }

    /** Checks the expanded header, including actions produced by custom components.
     * @since 7.15.0 */
    @ApiStatus.Internal
    public void checkDrawing(Drawing<?> drawing) {
        if (!drawing.actions().isEmpty()) checkNavigation();
        int index = 0;
        for (var command : drawing.commands()) {
            if (command instanceof DrawCommand.NativeControl control
                    && (index >= form.inputs().size() || control.input() != form.inputs().get(index++))) {
                throw new IllegalArgumentException("Unexpected native field " + control.input().key());
            }
        }
        if (index != form.inputs().size()) throw new IllegalArgumentException("Missing native field");
    }

    private void checkNavigation() {
        if (!discard) {
            throw new IllegalArgumentException("Header controls discard unsaved input. Use below(key, node) for native buttons below the inputs or allowDiscardOnNavigation() for navigation");
        }
    }

    /** Native box height excluding the caption. Keep the interior a multiple of the 18-pixel sprite.
     * @since 7.15.0 */
    @ApiStatus.Internal
    public static int boxHeight(int lines) {
        if (lines == 1) return HEIGHT;
        return lines <= 3 ? 38 : 56;
    }

    private int height(FormInput<?> input) {
        if (input instanceof TextInput text) return LINE + 4 + boxHeight(text.maxLines());
        return top==0 && input instanceof ToggleInput ? CHECKBOX : HEIGHT;
    }

    // A whole number of body lines, followed by the native gap. Reserve a line for validation.
    private int firstRow() {
        // The plate advances 151 pixels. A second, wider line prevents client reflow.
        return Math.max(2, Math.ceilDiv(top + headerHeight, LINE) + (form.hasRules() || error != null ? 1 : 0)) * LINE + GAP - top;
    }

    /** @since 7.15.0 */
    @Override
    @ApiStatus.Experimental
    public Node<A> build(BuildScope scope) {
        int width = scope.width();
        if (width < 100) throw new IllegalArgumentException("FormPage needs at least 100 pixels of width");
        var layers = new ArrayList<Node.At<A>>();
        if (headerHeight > 0) {
            layers.add(new Node.At<>(0, 0, Node.box(Style.builder().width(width).height(headerHeight).build(), header)));
        }
        int y = firstRow();
        if (error != null) {
            layers.add(new Node.At<>(0, y - GAP - LINE, Node.box(Style.builder().width(width).height(LINE).build(),
                    new Node.Label<>(error, FontSize.BODY,
                    scope.theme().danger(), false, Node.Overflow.WRAP))));
        }
        for (int i=0; i<form.inputs().size(); i++) {
            var input = form.inputs().get(i);
            int height = height(input);
            int w = width-10;
            if (top != 0 && (input instanceof SliderInput || input instanceof TextInput)) w = width(i);
            layers.add(new Node.At<>((width-w)/2, y, new Node.NativeControl<>(input, w, height)));
            y += height + GAP;
        }
        return new Node.Stack<>(width, y - GAP, layers);
    }

    /** Plain semantic content. The session presents the original form for native submission.
     * @since 7.15.0 */
    @Override
    @ApiStatus.Experimental
    public Node<A> buildPlain(BuildScope scope) {
        var nodes = new ArrayList<Node<A>>();
        if (error != null) nodes.add(Node.text(error));
        if (headerHeight > 0) nodes.add(header);
        for (var line : form.body()) nodes.add(Node.text(line));
        for (var input : form.inputs()) nodes.add(new Node.NativeControl<>(input, scope.width(), height(input)));
        return Node.column(GAP, nodes);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Builder<A> {
        private final Form form;
        private final Function<? super FormResponse, ? extends A> mapper;
        private final Layout.Builder<A> layout;
        private Node<A> header = new Node.Space<>(0, 0);
        private int height;
        private Layout.Appearance appearance = Layout.Appearance.PANEL;
        private boolean discard;
        private final Map<String,Node<A>> controls = new LinkedHashMap<>();
        private final Map<Integer,List<Node<A>>> faces = new HashMap<>();
        private final Map<Integer,Text> labels = new HashMap<>();
        private Integer ink;
        private Integer thumb;
        private Node<A> submitFace;
        private Node<A> leaveFace;
        private final Map<Integer,Integer> widths = new HashMap<>();
        private final Map<Integer,Integer> backgrounds = new HashMap<>();
        private final Map<Integer,Integer> borders = new HashMap<>();
        private final Map<Integer,Integer> radii = new HashMap<>();
        private final Map<Integer,Integer> tracks = new HashMap<>();

        /**
         * Adds a single-action component as one native button below the panel inputs and Submit.
         * For example {@code builder.below("add", Node.button(Text.plain("+"), "add"))}.
         * A direct Node.button fills the square-cornered 278 by 20 slot with its label centered.
         * Keep the same unique key and position for rapid clicks on the same operation.
         * Reuse the same {@link Form} instance to retain edits and queued clicks.
         * Build a fresh form for each record, even when sharing field constants. Only Submit validates the form.
         * The ordinary form omits these buttons. Supply a fallback if they are essential.
         * @since 7.15.0
         */
        @ApiStatus.Experimental
        public Builder<A> below(String key, Node<A> node) {
            Node<A> face = node;
            if (node instanceof Node.Target<A> target && target.child() instanceof Button<A> button)
                face = new Node.Target<>(target.name(),target.action(),target.hint(),target.key(),
                        new Node.Align<>(Node.Alignment.CENTER,Node.Alignment.CENTER,Node.text(button.name())));
            if (key.isBlank() || controls.putIfAbsent(key, Objects.requireNonNull(face)) != null)
                throw new IllegalArgumentException("Expected a unique nonblank control key");
            return this;
        }

        /** Replace the panel Submit face in a panel-colored 108 by 15 slot. Plain labels are centered.
         * Taller faces fail layout. Nested actions are unsupported.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> submitFace(Node<A> face) {
            submitFace = Objects.requireNonNull(face);
            return this;
        }

        /** Replace the panel Leave face in a square-cornered 108 by 20 slot. Nested actions are unsupported.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> leaveFace(Node<A> face) {
            leaveFace = Objects.requireNonNull(face);
            return this;
        }

        /** Panel text field width in pixels, 106, 194 (default) or 282.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> width(TextInput input, int pixels) {
            if (pixels != 106 && pixels != 194 && pixels != 282)
                throw new IllegalArgumentException("Text field width must be 106, 194 or 282");
            widths.put(index(input), pixels);
            return this;
        }

        /** Panel slider width in pixels, 110 (default), 178 or 266. Wider tracks contain the caption and value.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> width(SliderInput input, int pixels) {
            if (pixels != 110 && pixels != 178 && pixels != 266)
                throw new IllegalArgumentException("Slider width must be 110, 178 or 266");
            widths.put(index(input), pixels);
            return this;
        }

        private int index(FormInput<?> input) {
            for (int i = 0; i < form.inputs().size(); i++) if (form.inputs().get(i) == input) return i;
            throw new IllegalArgumentException("Use the field instance supplied to this form");
        }

        /** Draw both native toggle states in a 278 by 20 panel slot. Nested actions are unsupported.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> render(ToggleInput input, Function<Boolean,Node<A>> face) {
            faces.put(index(input), List.of(face.apply(false), face.apply(true)));
            return this;
        }

        /** Draw each native choice in a 278 by 20 panel slot, in option order.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public <T> Builder<A> render(ChoiceInput<T> input, Function<T,Node<A>> face) {
            faces.put(index(input), List.copyOf(input.options().stream().map(o -> face.apply(o.value())).toList()));
            return this;
        }

        /** Override the panel caption. Keep the original form label meaningful for plain clients.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> label(FormInput<?> input, Text label) {
            labels.put(index(input), Objects.requireNonNull(label));
            return this;
        }

        /** Input corner radius in logical pixels (0 through 8).
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> radius(TextInput input, int radius) {
            if (radius < 0 || radius > 8) throw new IllegalArgumentException("Input radius must be 0..8");
            radii.put(index(input), radius);
            return this;
        }

        /** Set the panel background color (RGB) with both packs active. The main pack alone applies a tint.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> background(TextInput input, int rgb) {
            LayoutChecks.rgb(rgb, "background");
            backgrounds.put(index(input), rgb);
            return this;
        }

        /** Set the panel border color (RGB) with both packs active. The main pack alone applies a tint.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> border(TextInput input, int rgb) {
            LayoutChecks.rgb(rgb, "border");
            borders.put(index(input), rgb);
            return this;
        }

        /** Set the panel track color (RGB) with both packs active. The main pack alone applies a tint.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> track(SliderInput input, int rgb) {
            LayoutChecks.rgb(rgb, "track");
            tracks.put(index(input), rgb);
            return this;
        }

        /** Choose the nearest of eight input text colors for this entire panel (optional shader pack).
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> textColor(int rgb) {
            LayoutChecks.rgb(rgb, "textColor");
            if (ink != null && ink != rgb) throw new IllegalArgumentException("textColor is shared by all fields on a page");
            ink = rgb;
            return this;
        }

        /** Choose the nearest of four slider handle colors for this entire panel (optional shader pack).
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> thumbColor(int rgb) {
            LayoutChecks.rgb(rgb, "thumbColor");
            if (thumb != null && thumb != rgb) throw new IllegalArgumentException("thumbColor is shared by all fields on a page");
            thumb = rgb;
            return this;
        }

        private Builder(Form form, Function<? super FormResponse, ? extends A> mapper) {
            this.form = Objects.requireNonNull(form);
            this.mapper = Objects.requireNonNull(mapper);
            layout = Layout.builder(form.title());
            if (form.explicitTheme() != null) layout.theme(form.explicitTheme());
        }

        /** Reserves a fixed number of pixels above the inputs.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> header(Node<A> node, int pixels) {
            if (pixels < 1 || pixels > Layout.CONTENT_HEIGHT) throw new IllegalArgumentException("Invalid header height");
            header = Objects.requireNonNull(node);
            height = pixels;
            return this;
        }

        /** Allows actions that discard unsubmitted edits. Header actions cannot send values.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> allowDiscardOnNavigation() { discard = true; return this; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> appearance(Layout.Appearance value) { appearance = Objects.requireNonNull(value); return this; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> theme(Theme value) { layout.theme(value); return this; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> fallback(UiIntent<? extends A> intent) { layout.fallback(intent); return this; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Layout<A> build() { return layout.appearance(appearance).root(new FormPage<>(this)).build(); }
    }
}
