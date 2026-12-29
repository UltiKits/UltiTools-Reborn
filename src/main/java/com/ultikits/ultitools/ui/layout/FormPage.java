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
import java.util.ArrayList;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * A page root with a drawn header and one column of native inputs. Only submission carries
 * field values. Navigation replaces the controls and discards unsaved edits.
 * Use the original form's body for instructions needed without the resource pack.
 * <pre>{@code
 * var note = TextInput.builder("note", Text.plain("Note")).build();
 * var form = Form.builder(Text.plain("Order")).input(note)
 *         .required(note, Text.plain("Enter a note")).build();
 * record Save(String note) {}
 * Layout<Save> page = FormPage.of(form, r -> new Save(r.get(note)))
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
    private static final int TOGGLE_WIDTH = CHECKBOX + 4;
    private final int top;
    private final Form form;
    private final Function<? super FormResponse, ? extends A> mapper;
    private final Node<A> header;
    private final int headerHeight;
    private final boolean discard;
    private final @Nullable Text error;

    private FormPage(Builder<A> builder) {
        form = builder.form;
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
            if (!(field instanceof TextInput text && text.maxLines() == 1
                    || field instanceof ToggleInput || field instanceof SliderInput || field instanceof ChoiceInput<?>)) {
                throw new IllegalArgumentException("Field " + field.key() + " needs single-line text, toggle, slider or choice");
            }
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
            throw new IllegalArgumentException("Navigation discards unsaved input. Use allowDiscardOnNavigation()");
        }
    }

    private static int height(FormInput<?> input) { return input instanceof ToggleInput ? CHECKBOX : HEIGHT; }

    // A whole number of body lines, followed by the native gap. Reserve a line for validation.
    private int firstRow() {
        return Math.max(1, Math.ceilDiv(top + headerHeight, LINE) + (form.hasRules() ? 1 : 0)) * LINE + GAP - top;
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
            layers.add(new Node.At<>(0, y - GAP - LINE, new Node.Label<>(error, FontSize.BODY,
                    scope.theme().danger(), false, Node.Overflow.WRAP)));
        }
        for (var input : form.inputs()) {
            int height = height(input);
            int controlWidth = switch (input) {
                case ToggleInput _ -> TOGGLE_WIDTH;
                case TextInput _ -> width - 2 * Math.min(72, width / 4);
                default -> width - 10;
            };
            int inset = (width - controlWidth) / 2;
            if (input instanceof TextInput || input instanceof ToggleInput) {
                var label = new Node.Label<A>(input.label(), FontSize.BODY, null, false, Node.Overflow.ELLIPSIS);
                int available = inset - 8;
                var style = Style.builder().width(available).height(label.size().pixels()).build();
                Node<A> caption = Node.box(style, label);
                if (scope.width(label.text(), label.size(), label.bold()) > available) {
                    caption = new Node.Target<>(label.text(), null, label.text(), null, caption);
                }
                layers.add(new Node.At<>(4, y + (height - label.size().pixels()) / 2, caption));
            }
            layers.add(new Node.At<>(inset, y, new Node.NativeControl<>(input, controlWidth, height)));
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

        private Builder(Form form, Function<? super FormResponse, ? extends A> mapper) {
            this.form = Objects.requireNonNull(form);
            this.mapper = Objects.requireNonNull(mapper);
            layout = Layout.builder(form.title());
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

        /** Allows actions that discard unsubmitted edits. Only the native submit button sends values.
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
