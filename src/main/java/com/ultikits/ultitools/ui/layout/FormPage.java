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
import java.util.function.BiFunction;
import java.util.function.BiConsumer;
import com.ultikits.ultitools.ui.layout.FormPart.State;
import com.ultikits.ultitools.ui.layout.PartComponent.RenderContext;
import java.util.function.Consumer;
import java.util.function.Function;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * A page root with a drawn header and one column of native inputs. Native draft buttons below the fields retain non-sensitive edits when the same {@link Form} instance is redrawn.
 * Clicking one removes input focus and scrolls long text to the end. Click the field to resume typing.
 * Edits typed after the last click cannot be recovered from its response. Navigation replaces the controls and discards unsaved edits.
 * Both views include the form status, summary, body, header text and additional buttons.
 * The scrolling form canvas is 540 pixels (60 nine-pixel rows), allowing six 69-pixel fields,
 * six 10-pixel gaps and 66 pixels of heading and validation. Submit and subsequent buttons do not count toward height.
 * The header, title, introductory text and validation share the ordinary 162-pixel drawing area.
 * With rules or a multiline input whose maximum length permits too many line feeds,
 * reserve the greater of 16 pixels and the wrapped status height, even without a status.
 * Errors replace the status in that space. Longer errors end with an ellipsis.
 * Summary, custom header and body follow in that order. Allow two pixels between text entries.
 * Round the combined height including the title up to a multiple of nine (minimum 18), then add the field gap.
 * The separate 512 KiB component JSON limit includes buttons, tooltips, options and current field values.
 * With short labels and the default plate, twelve single-line fields with four additional buttons use
 * about 251 KiB, ten choices with ten options each 288 KiB and seventeen with five each 277 KiB.
 * Larger forms use the fallback.
 * Supply server-localized labels. Client-side translations can appear as keys on the drawn page.
 * An explicit fallback applies on first display and button redraws. If a validation retry cannot be drawn,
 * the original form reopens with the submitted values and error.
 * With no introductory content or rules, the height limit allows twelve labeled single-line fields (33 pixels each),
 * or seventeen toggles, sliders or choices. Fields of 2-3 lines use 38 pixels and longer fields use 56.
 * With a title and feedback alone, eleven single-line fields or sixteen toggles fit.
 * Hover Leave for shortened captions. Submit follows the fields. Both appearances share all controls.
 * A panel adds 38 pixels after the fields. At 174 pixels of scroll space, a form without
 * heading content beyond the title scrolls when 56 (74 with feedback) + 43 per single-line field (61 or 79 for multiline) + 30 per slider, choice or
 * toggle exceeds 174. Examples include three text fields, four sliders or choices, four toggles,
 * or a toggle with one text field and two sliders.
 * Each additional button adds 22 pixels and may require scrolling even at 204 pixels.
 * <pre>{@code
 * var note = TextInput.builder("note", Text.plain("Note")).build();
 * var form = Form.builder(Text.plain("Order")).input(note)
 *         .required(note, Text.plain("Enter a note")).build();
 * record Save(String note) {}
 * Layout<Save> page = FormPage.of(form, r -> new Save(r.get(note)))
 *         .style(FormPart.INPUT, (s, st) -> s.radius(4).border(0x437dbc).textColor(0x132238))
 *         .header(Node.text(Text.plain("Delivery")), 12).build();
 * }</pre>
 * @since 7.15.0
 */
@ApiStatus.Experimental
public final class FormPage<A> implements UiComponent<A> {
    private static final int LINE = 9;
    /** Height available to the form renderer. */
    @ApiStatus.Internal public static final int CANVAS_HEIGHT = 60 * LINE;

    /** Identifies a canvas overflow without logging the values of any fields. */
    @ApiStatus.Internal
    public static final class Overflow extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;
        private final long actual;
        private final int limit;
        private final int oversizedHeaderHeight;

        private Overflow(long actual, int limit, int oversizedHeaderHeight) {
            super("FormPage needs " + actual + " pixels, limit " + limit + ". "
                    + (oversizedHeaderHeight == 0 ? "" : "Header needs " + oversizedHeaderHeight + " pixels, limit " + Layout.contentHeight() + ". ")
                    + "Shorten the header or split the form.");
            this.oversizedHeaderHeight = oversizedHeaderHeight;
            this.actual = actual;
            this.limit = limit;
        }

        public int oversizedHeaderHeight() { return oversizedHeaderHeight; }
        public long actual() { return actual; }
        public int limit() { return limit; }
    }
    private static final int GAP = 10;
    private static final int HEIGHT = 20;
    private static final int[] INK = {0x132238,0,0x0c443a,0x552041,0xffffff,0xd5e8ff,0xb8fada,0xffe1b8};
    private static final int[] THUMBS = {0x102a59,0x004236,0x621a34,0x351760};
    private final PageParts<A,FormPart,State> parts;
    private final List<PageParts<A,FormPart,State>> fields;
    private final List<Style> nativeStyles;
    private final Integer ink;
    private final Integer thumb;
    private final Map<String,Node<A>> controls;
    private final Map<String,Function<FormResponse,? extends A>> drafts;
    private final int top;
    private final Theme theme;
    private final Form form;
    private final Function<? super FormResponse, ? extends A> mapper;
    private final Node<A> header;
    private final int headerHeight;
    private final boolean discard;
    private final Set<String> discardKeys;
    private final @Nullable Text error;
    private final boolean sheet;

    /** No module can choose these widths. The Java 26.4 controls shader fills such a track and removes such a field's own frame. */
    @ApiStatus.Internal public static final int FILLED_TRACK = 264;

    @ApiStatus.Internal public int width(int index) {
        int width = nativeStyles.get(index).width();
        if (!sheet) return width;
        return switch (form.inputs().get(index)) {
            case SliderInput ignored -> FILLED_TRACK;
            // Two pixels less would give the smallest field the middle part of the 108px Submit button.
            case TextInput ignored -> width == 106 ? 102 : width-2;
            default -> width;
        };
    }

    @ApiStatus.Internal public boolean sheet() { return sheet; }

    /** Zero without a title. */
    @ApiStatus.Internal public int titleHeight() { return top; }

    private static FormPart kind(FormInput<?> input) {
        return switch (input) {
            case TextInput ignored -> FormPart.INPUT;
            case SliderInput ignored -> FormPart.TRACK;
            case ChoiceInput<?> ignored -> FormPart.CHOICE;
            case ToggleInput ignored -> FormPart.TOGGLE;
        };
    }

    private Style nativeStyle(int index, Theme theme) {
        var field = form.inputs().get(index);
        var part = kind(field);
        if (part != FormPart.INPUT && part != FormPart.TRACK) return PageParts.EMPTY;
        var state = new State(field,-1,null);
        var defaults = Style.builder();
        if (part == FormPart.INPUT) defaults.width(194).radius(4);
        else defaults.width(110);
        var base = parts.apply(part,state,theme.partStyle(part,defaults,state));
        var style = fields.get(index).apply(part,state,base.toBuilder());
        if (!Objects.equals(style.textColor(),base.textColor()))
            throw new IllegalArgumentException("Input textColor is shared. Use style(FormPart.INPUT, ...) on the page");
        var allowed = Style.builder().width(style.width()).fill(style.fill());
        if (part == FormPart.INPUT) {
            int radius = style.topLeftRadius();
            if (radius > 8 || !List.of(106,194,282).contains(style.width()))
                throw new IllegalArgumentException("INPUT needs a framework-supported width of 106, 194 or 282 and radius 0..8");
            PageParts.require(part,style,allowed.radius(radius).border(style.border()).textColor(style.textColor()),
                    "width, fill, border, uniform radius and page textColor");
        } else {
            if (!List.of(110,178,266).contains(style.width()))
                throw new IllegalArgumentException("TRACK needs a framework-supported width of 110, 178 or 266");
            PageParts.require(part,style,allowed,"width and fill");
        }
        return style;
    }

    private static Integer shared(boolean seen, Integer previous, Integer next, String name) {
        if (seen && !Objects.equals(previous,next))
            throw new IllegalArgumentException(name+" is shared by the page. Choose one color");
        return next;
    }

    @ApiStatus.Internal
    public Node<A> face(BuildScope scope, int index, FormPart part, int option, Node<A> content) {
        var field = index < 0 ? null : form.inputs().get(index);
        var local = index < 0 ? null : fields.get(index);
        if (!parts.custom(scope.theme(),part) && (local == null || !local.has(part))) return null;
        var state = optionState(field,option);
        if (part == FormPart.INPUT || part == FormPart.TRACK) {
            if (local.renders(part)) return local.node(scope,part,state,PageParts.EMPTY,content);
            if (!parts.renders(part) && !scope.theme().renders(part)) return null;
            return parts.node(scope,part,state,PageParts.EMPTY,content);
        }
        Style style = faceStyle(index,part,state);
        if (sheet && part == FormPart.LABEL) style = fitted(style,scope.width());
        var source = local != null && local.renders(part) ? local : parts;
        if (part == FormPart.SUBMIT) return source.button(scope,part,state,style,content,form.submit());
        return source.node(scope,part,state,style,faceContent(scope,index,part,state,style,content));
    }

    private Node<A> faceContent(BuildScope scope, int index, FormPart part, State state, Style style, Node<A> content) {
        if (part == FormPart.TOGGLE && scope.theme().styles(TogglePart.class))
            return themedToggle(scope,index,state,content);
        if (part == FormPart.CHOICE || part == FormPart.TOGGLE || part == FormPart.LABEL) return content;
        return Node.align(Objects.requireNonNullElse(style.textAlign(),Node.Alignment.CENTER),Node.Alignment.CENTER,content);
    }

    private static State optionState(FormInput<?> field, int option) {
        Object value = option < 0 ? null : field instanceof ChoiceInput<?> choice
                ? choice.options().get(option).value() : option == 1;
        return new State(field,option,value);
    }

    private Node<A> themedToggle(BuildScope scope, int index, State state, Node<A> content) {
        // The native control owns the action. A null result leaves the themed face unbound.
        var toggle = Controls.<A>toggle(form.inputs().get(index).label(),state.on(),ignored -> null);
        if (content instanceof Node.Stack<A> row &&
                (parts.custom(scope.theme(),FormPart.LABEL) || fields.get(index).has(FormPart.LABEL))) {
            toggle = toggle.render(TogglePart.LABEL,ignored -> row.layers().getFirst().child());
        }
        return toggle.build(scope);
    }

    /** A label may fill the track that the module chose. The track of a long form can be narrower. */
    private static Style fitted(Style style, int width) {
        int room = width-style.marginLeft()-style.marginRight();
        if (Math.max(style.width(),style.minWidth()) <= room) return style;
        return style.toBuilder().width(Math.min(style.width(),room)).minWidth(Math.min(style.minWidth(),room)).build();
    }

    private Style faceStyle(int index, FormPart part, State state) {
        Style base = parts.style(theme,part,state,form.submit());
        return index < 0 ? base : fields.get(index).apply(part,state,base.toBuilder());
    }

    @ApiStatus.Internal public int captionWidth(int index) {
        return switch (form.inputs().get(index)) {
            case SliderInput ignored -> width(index)==110 ? 65 : width(index)-80;
            // In a long form the field itself is up to four pixels narrower.
            case TextInput ignored -> nativeStyles.get(index).width();
            case ToggleInput ignored -> 206;
            case ChoiceInput<?> ignored -> 152;
        };
    }

    private void validateFaces() {
        PageParts.slot(FormPart.SUBMIT,faceStyle(-1,FormPart.SUBMIT,new State(null,-1,null)),108,15);
        for (int i=0;i<form.inputs().size();i++) {
            var field = form.inputs().get(i);
            PageParts.slot(FormPart.LABEL,faceStyle(i,FormPart.LABEL,optionState(field,-1)),captionWidth(i),10);
            int count = field instanceof ChoiceInput<?> c ? c.options().size() : field instanceof ToggleInput ? 2 : 0;
            for (int j=0;j<count;j++)
                PageParts.slot(kind(field),faceStyle(i,kind(field),optionState(field,j)),278,20);
        }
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

    @ApiStatus.Internal public int background(int i, int fallback) { return Objects.requireNonNullElse(nativeStyles.get(i).fill(),fallback); }
    @ApiStatus.Internal public int border(int i, int fallback) { return Objects.requireNonNullElse(nativeStyles.get(i).border(),fallback); }
    /** The smooth corners behind the fields of a long form have up to seven pixels. */
    @ApiStatus.Internal public int radius(int i) {
        int radius = nativeStyles.get(i).topLeftRadius();
        return sheet ? Math.min(7,radius) : radius;
    }
    @ApiStatus.Internal public int track(int i, int fallback) { return background(i,fallback); }

    @ApiStatus.Internal
    public A draftAction(String key, A original, FormResponse response) {
        var fn = drafts.get(key);
        return fn == null ? original : Objects.requireNonNull(fn.apply(response),"draft action");
    }

    /** @since 7.16.0 */
    @ApiStatus.Internal @ApiStatus.Experimental
    public boolean discardsEdits(String key) { return discardKeys.contains(key); }

    @ApiStatus.Internal public Map<String,Node<A>> controls() { return controls; }

    private FormPage(Builder<A> builder, @Nullable Text message) {
        theme = builder.theme;
        form = builder.form;
        drafts = Map.copyOf(builder.drafts);
        controls = Collections.unmodifiableMap(new LinkedHashMap<>(builder.controls));
        parts = builder.parts.build();
        fields = form.inputs().stream().map(field -> builder.fields.getOrDefault(field,new PageParts.Builder<>()).build()).toList();
        var styles = new ArrayList<Style>();
        Integer text = null;
        Integer handle = null;
        boolean hasText = false;
        boolean hasSlider = false;
        for (var input : form.inputs()) {
            var style = nativeStyle(styles.size(),builder.theme);
            styles.add(style);
            if (input instanceof TextInput) {
                text = shared(hasText,text,style.textColor(),"INPUT textColor");
                hasText = true;
            }
            if (input instanceof SliderInput) {
                var knob = parts.style(builder.theme,FormPart.THUMB,new State(input,-1,null));
                PageParts.require(FormPart.THUMB,knob,Style.builder().fill(knob.fill()),"page fill");
                handle = shared(hasSlider,handle,knob.fill(),"THUMB fill");
                hasSlider = true;
            }
        }
        for (var part : FormPart.values()) {
            if (parts.has(part) && part != FormPart.LABEL && part != FormPart.SUBMIT
                    && form.inputs().stream().noneMatch(f -> kind(f) == (part == FormPart.THUMB ? FormPart.TRACK : part)))
                throw new IllegalArgumentException(part+" has no matching field. Remove the page override or use Theme");
        }
        nativeStyles = List.copyOf(styles);
        validateFaces();
        ink = text;
        thumb = handle;
        mapper = builder.mapper;
        header = builder.header;
        headerHeight = builder.height;
        discard = builder.discard;
        discardKeys = Set.copyOf(builder.discardKeys);
        error = message;
        sheet = false;
        top = builder.noTitle ? 0 : FontSize.TITLE.pixels() + 4;
        checkHeader(header);
    }

    @ApiStatus.Internal public Node<A> header() { return header; }

    private FormPage(FormPage<A> source, @Nullable Text message, boolean sheet) {
        this.sheet = sheet;
        theme = source.theme;
        top = source.top;
        form = source.form;
        controls = source.controls;
        drafts = source.drafts;
        parts = source.parts;
        fields = source.fields;
        nativeStyles = source.nativeStyles;
        ink = source.ink;
        thumb = source.thumb;
        mapper = source.mapper;
        header = source.header;
        headerHeight = source.headerHeight;
        discard = source.discard;
        discardKeys = source.discardKeys;
        error = message;
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> Builder<A> of(Form form, Function<? super FormResponse, ? extends A> mapper) {
        return new Builder<>(form, mapper);
    }

    /** Re-evaluate field styles and reserved space when a layout is copied. */
    @ApiStatus.Internal
    public FormPage<A> forLayout(Theme next, boolean hideTitle) {
        if (theme == next && top == (hideTitle ? 0 : FontSize.TITLE.pixels()+4)) return this;
        var copy = new Builder<A>(form,mapper);
        copy.theme = next;
        copy.noTitle = hideTitle;
        copy.header = header;
        copy.height = headerHeight;
        copy.discard = discard;
        copy.discardKeys.addAll(discardKeys);
        copy.controls.putAll(controls);
        copy.drafts.putAll(drafts);
        parts.copyTo(copy.parts);
        for (int i=0; i<fields.size(); i++)
            fields.get(i).copyTo(copy.fields.computeIfAbsent(form.inputs().get(i), ignored -> new PageParts.Builder<>()));
        var page = new FormPage<>(copy,error);
        return sheet ? page.onSheet() : page;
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
    public FormPage<A> withError(Text message) { return new FormPage<>(this, Objects.requireNonNull(message), sheet); }

    /** The same page with controls that do not need the form header behind them. */
    @ApiStatus.Internal
    public FormPage<A> onSheet() { return new FormPage<>(this, error, true); }

    private void checkHeader(Node<?> node) {
        switch (node) {
            case Node.Target<?> target -> checkHeader(target.child());
            case Node.Align<?> align -> checkHeader(align.child());
            case Node.Box<?> box -> checkHeader(box.child());
            case Node.Fill<?> fill -> checkHeader(fill.child());
            case Node.Flexible<?> flexible -> checkHeader(flexible.child());
            case Node.Flow<?> flow -> flow.children().forEach(this::checkHeader);
            case Node.Stack<?> stack -> stack.layers().forEach(at -> checkHeader(at.child()));
            case Node.NativeControl<?> ignored ->
                    throw new IllegalArgumentException("No inputs or overlays in a form header");
            case Node.Overlay<?> ignored ->
                    throw new IllegalArgumentException("No inputs or overlays in a form header");
            case FormPage<?> ignored ->
                    throw new IllegalArgumentException("No inputs or overlays in a form header");
            default -> { /* Custom components are checked in the final drawing. */ }
        }
    }

    /** Checks the expanded header, including actions produced by custom components.
     * @since 7.15.0 */
    @ApiStatus.Internal
    public void checkDrawing(Drawing<?> drawing) {
        if (!drawing.actions().isEmpty()) checkNavigation(failure -> { throw failure; });
        int index = 0;
        for (var command : drawing.commands()) {
            if (command instanceof DrawCommand.NativeControl control
                    && (index >= form.inputs().size() || control.input() != form.inputs().get(index++))) {
                throw new IllegalArgumentException("Unexpected native field " + control.input().key());
            }
        }
        if (index != form.inputs().size()) throw new IllegalArgumentException("Missing native field");
    }

    /** Applies the same header policy to both presentations.
     * @since 7.15.0 */
    @ApiStatus.Internal
    public boolean checkNavigation(Consumer<IllegalArgumentException> warning) {
        if (!discard) {
            warning.accept(new IllegalArgumentException("Header controls discard unsaved input. Use below(key, node) for native buttons below the inputs or allowDiscardOnNavigation() for navigation"));
        }
        return discard;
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
        return HEIGHT;
    }

    private Node<A> feedback(BuildScope scope) {
        var status = form.status() == null ? null : Node.<A>text(form.status()).color(scope.theme().warning());
        // Form.firstError also checks line feeds. A button redraw can replace a short initial value.
        boolean canFail = form.hasRules() || form.inputs().stream().anyMatch(input ->
                input instanceof TextInput text && text.maxLines() > 1 && text.maxLength() >= text.maxLines());
        if (!canFail) return status;
        int line = FontSize.BODY.pixels();
        int height = status == null ? 0 : Drawing.record(status,scope,Integer.MAX_VALUE).height();
        int rows = Math.max(2, height / line);
        var slot = Style.builder().height(rows * line).maxLines(rows).build();
        if (error != null) return Node.box(slot, Node.<A>text(error).size(FontSize.BODY)
                .color(scope.theme().danger()).bold(false));
        return Node.box(slot, status == null ? Node.space(0,0) : status);
    }

    private int introduction(BuildScope scope, List<Node.At<A>> layers) {
        int inset = form.icon() == null ? 0 : 12;
        var textScope = scope.withSize(scope.width() - inset, Integer.MAX_VALUE);
        var lines = new ArrayList<Node<A>>();
        var slot = feedback(textScope);
        if (slot != null) lines.add(slot);
        if (form.summary() != null) lines.add(Node.<A>text(form.summary()).color(scope.theme().muted()));
        if (inset > 0) layers.add(Node.at(0,lines.isEmpty() ? headerHeight : 0,Node.icon(form.icon(),8)));
        int y = 0;
        if (!lines.isEmpty()) {
            var metadata = Node.column(2,lines);
            layers.add(Node.at(inset,0,metadata));
            y = Drawing.record(metadata,textScope,Integer.MAX_VALUE).height();
        }
        if (headerHeight > 0) {
            var style = Style.builder().width(scope.width()).height(headerHeight).build();
            layers.add(Node.at(0,y,Node.box(style,header)));
        }
        if (!form.body().isEmpty()) {
            if (!lines.isEmpty()) y += 2;
            var body = Node.column(2,form.body().stream().map(Node::<A>text).toList());
            layers.add(Node.at(inset,y + headerHeight,body));
            y += Drawing.record(body,textScope,Integer.MAX_VALUE).height();
        }
        return headerHeight + Math.max(y, inset == 0 ? 0 : 8);
    }

    /** @since 7.15.0 */
    @Override
    @ApiStatus.Experimental
    public Node<A> build(BuildScope scope) {
        int width = scope.width();
        if (width < 100) throw new IllegalArgumentException("FormPage needs at least 100 pixels of width");
        var layers = new ArrayList<Node.At<A>>();
        // The plate advances 151 pixels. A second, wider line prevents client reflow.
        int headerPixels = Math.max(2, Math.ceilDiv(top + introduction(scope,layers), LINE)) * LINE;
        int y = headerPixels + GAP - top;
        long actual = headerPixels;
        for (var field : form.inputs()) actual += GAP + height(field);
        boolean tallHeader = headerPixels > Layout.contentHeight();
        if (actual > CANVAS_HEIGHT) throw new Overflow(actual, CANVAS_HEIGHT, tallHeader ? headerPixels : 0);
        if (tallHeader) throw new Overflow(headerPixels, Layout.contentHeight(), 0);
        for (int i=0; i<form.inputs().size(); i++) {
            var input = form.inputs().get(i);
            int height = height(input);
            int w = width-10;
            if (input instanceof SliderInput || input instanceof TextInput) w = width(i);
            layers.add(Node.at((width-w)/2, y, new Node.NativeControl<>(input, w, height)));
            y += height + GAP;
        }
        return Node.stack(width, y - GAP, layers);
    }

    /** Plain semantic content. The session presents the original form for native submission.
     * @since 7.15.0 */
    @Override
    @ApiStatus.Experimental
    public Node<A> buildPlain(BuildScope scope) {
        var nodes = new ArrayList<Node<A>>();
        if (error != null) nodes.add(Node.text(error));
        else if (form.status() != null) nodes.add(Node.text(form.status()));
        if (form.summary() != null) nodes.add(Node.text(form.summary()));
        if (headerHeight > 0) nodes.add(header);
        for (var line : form.body()) nodes.add(Node.text(line));
        for (var input : form.inputs()) nodes.add(new Node.NativeControl<>(input, scope.width(), height(input)));
        nodes.addAll(controls.values());
        return Node.column(GAP, nodes);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Builder<A> {
        private final Form form;
        private final Function<? super FormResponse, ? extends A> mapper;
        private final Layout.Builder<A> layout;
        private Node<A> header = Node.space(0, 0);
        private int height;
        private boolean discard;
        private final Set<String> discardKeys = new HashSet<>();
        private final Map<String,Function<FormResponse,? extends A>> drafts = new HashMap<>();
        private final Map<String,Node<A>> controls = new LinkedHashMap<>();
        private final PageParts.Builder<A,FormPart,State> parts = new PageParts.Builder<>();
        private final Map<FormInput<?>,PageParts.Builder<A,FormPart,State>> fields = new IdentityHashMap<>();
        private Theme theme = Theme.LIGHT;
        private boolean noTitle;

        /**
         * Adds a single-action component as one native button below the panel inputs and Submit.
         * For example {@code builder.below("add", Controls.button(Text.plain("+"), "add"))}.
         * A disabled button retains its row on the panel and becomes text without the pack.
         * The panel face hides the native hover and keyboard highlight.
         * Java 26.3 still visits a disabled row on Tab, without a highlight or action.
         * The visible slot is 278 by 15 pixels. The native click area remains 278 by 20 pixels.
         * Keep the same unique key and position for rapid clicks on the same operation.
         * Reuse the same {@link Form} instance to retain edits and queued clicks.
         * Build a fresh form for each record, even when sharing field constants. Only Submit validates the form.
         * Use the three-argument overload to read the draft. Sensitive fields are empty in both presentations.
         * @since 7.15.0
         */
        @ApiStatus.Experimental
        public Builder<A> below(String key, Node<A> node) {
            Node<A> face = node instanceof PartComponent<A,?,?> parts ? parts.inFormSlot() : node;
            if (key.isBlank() || controls.putIfAbsent(key, Objects.requireNonNull(face)) != null)
                throw new IllegalArgumentException("Expected a unique nonblank control key");
            return this;
        }

        /**
         * Maps current edits to an action instead of sending the component's fixed action.
         * For example {@code below("check", Controls.button(label, "check"), r -> r.get(name))}.
         * The response and all values are non-null. Text may be empty and form rules have
         * not run. Sensitive text is always empty. Other fields must be present and well formed. Return a non-null action.
         * @since 7.15.0
         */
        @ApiStatus.Experimental
        public Builder<A> below(String key, Node<A> node, Function<FormResponse,? extends A> action) {
            Objects.requireNonNull(action);
            below(key,node);
            drafts.put(key,action);
            return this;
        }

        /**
         * Adds a navigation button below Submit. Only the component action is delivered.
         * Even if the client sends edits, this button skips drafts, validation and submission.
         * For example {@code belowDiscarding("back", Controls.button(label, "back"))}.
         * The same key and size rules as {@link #below(String, Node)} apply.
         * @since 7.16.0
         */
        @ApiStatus.Experimental
        public Builder<A> belowDiscarding(String key, Node<A> node) {
            below(key, node);
            discardKeys.add(key);
            return this;
        }

        private PageParts.Builder<A,FormPart,State> field(FormInput<?> input, FormPart part) {
            if (form.inputs().stream().noneMatch(f -> f == input))
                throw new IllegalArgumentException("Use the field instance supplied to this form");
            if (part == FormPart.THUMB)
                throw new IllegalArgumentException("THUMB fill is shared. Use style(FormPart.THUMB, ...) on the page");
            if (part != FormPart.LABEL && part != kind(input))
                throw new IllegalArgumentException(part+" cannot style "+input.key()+". Use "+kind(input)+" or LABEL");
            return fields.computeIfAbsent(input, ignored -> new PageParts.Builder<>());
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> style(LayoutPart part, BiFunction<Style.Builder,LayoutPart.State,Style.Builder> fn) {
            layout.style(part,fn);
            return this;
        }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> render(LayoutPart part, Function<RenderContext<A,LayoutPart.State>,Node<A>> fn) {
            layout.render(part,fn);
            return this;
        }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> style(FormPart part, BiFunction<Style.Builder,State,Style.Builder> fn) {
            parts.style(part,fn);
            return this;
        }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> style(FormInput<?> input, FormPart part, BiFunction<Style.Builder,State,Style.Builder> fn) {
            field(input,part).style(part,fn);
            return this;
        }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> render(FormPart part, Function<RenderContext<A,State>,Node<A>> fn) {
            parts.render(part,fn);
            return this;
        }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> render(FormInput<?> input, FormPart part, Function<RenderContext<A,State>,Node<A>> fn) {
            field(input,part).render(part,fn);
            return this;
        }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> backgroundImage(String id) { layout.backgroundImage(id); return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> contentFill(boolean enabled) { layout.contentFill(enabled); return this; }
        /** Nonzero durations would push native inputs down by eleven pixels.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> fadeIn(java.time.Duration duration) { layout.fadeIn(duration); return this; }
        /** This version has no form footer. Use below(key, button) for a trailing action.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> footer(Node<A> node) { layout.footer(node); return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> noTitle() { noTitle = true; layout.noTitle(); return this; }

        private Builder(Form form, Function<? super FormResponse, ? extends A> mapper) {
            this.form = Objects.requireNonNull(form);
            this.mapper = Objects.requireNonNull(mapper);
            layout = Layout.builder(form.title());
            if (form.explicitTheme() != null) theme(form.explicitTheme());
        }

        /** Reserves a fixed number of pixels above the inputs.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> header(Node<A> node, int pixels) {
            if (pixels < 1 || pixels > Layout.contentHeight()) throw new IllegalArgumentException("Invalid header height");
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
        public Builder<A> appearance(Layout.Appearance value) { layout.appearance(Objects.requireNonNull(value)); return this; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> theme(Theme value) { theme = value; layout.theme(value); return this; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> fallback(UiIntent<? extends A> intent) { layout.fallback(intent); return this; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Layout<A> build() { return layout.root(new FormPage<>(this,null)).build(); }
    }
}
