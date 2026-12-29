package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.ui.layout.PartComponent.RenderContext;
import java.util.*;
import com.ultikits.ultitools.text.Text;
import java.util.function.BiFunction;
import java.util.function.Function;
import lombok.EqualsAndHashCode;
import org.jetbrains.annotations.ApiStatus;

/** Frozen callback table shared by page, form and field builders. */
@ApiStatus.Internal
@EqualsAndHashCode
public final class PageParts<A, P extends Enum<P> & Part<S>, S> {
    static final Style EMPTY = Style.builder().build();
    private final Map<P,BiFunction<Style.Builder,S,Style.Builder>> styles;
    private final Map<P,Function<RenderContext<A,S>,Node<A>>> renders;

    private PageParts(Builder<A,P,S> builder) {
        styles = Map.copyOf(builder.styles);
        renders = Map.copyOf(builder.renders);
    }

    @ApiStatus.Internal
    public static final class Builder<A, P extends Enum<P> & Part<S>, S> {
        private final Map<P,BiFunction<Style.Builder,S,Style.Builder>> styles = new HashMap<>();
        private final Map<P,Function<RenderContext<A,S>,Node<A>>> renders = new HashMap<>();

        public void style(P part, BiFunction<Style.Builder,S,Style.Builder> change) {
            styles.put(part, Objects.requireNonNull(change));
        }

        public void render(P part, Function<RenderContext<A,S>,Node<A>> render) {
            checkRender(part);
            renders.put(part, Objects.requireNonNull(render));
        }

        public PageParts<A,P,S> build() { return new PageParts<>(this); }
    }

    public void copyTo(Builder<A,P,S> target) {
        target.styles.putAll(styles);
        target.renders.putAll(renders);
    }

    /** Attribute inherited callbacks to their part without changing exceptions on explicit layouts. */
    public static Theme simpleFormTheme(Theme theme) {
        if (!theme.styles(FormPart.class) && !theme.styles(LayoutPart.class)
                && !theme.styles(ButtonPart.class) && !theme.styles(TogglePart.class)) return theme;
        var copy = theme.toBuilder();
        for (var part : FormPart.values()) guard(theme,copy,part);
        for (var part : LayoutPart.values()) guard(theme,copy,part);
        for (var part : ButtonPart.values()) guard(theme,copy,part);
        for (var part : TogglePart.values()) guard(theme,copy,part);
        return copy.build();
    }

    private static <S,P extends Enum<P> & Part<S>> void guard(Theme theme, Theme.Builder copy, P part) {
        if (theme.has(part)) copy.style(part,(base,state) -> invoke(part,() -> theme.partStyle(part,base,state)));
        if (theme.renders(part)) copy.render(part,ctx -> invoke(part,() -> theme.replace(part,ctx)));
    }

    private static <T> T invoke(Enum<?> part, java.util.function.Supplier<T> callback) {
        try { return Objects.requireNonNull(callback.get()); }
        catch (RuntimeException | LinkageError failure) { throw new CallbackFailure(part,failure); }
    }

    @ApiStatus.Internal
    public static final class CallbackFailure extends IllegalStateException {
        private static final long serialVersionUID = 1L;
        private final String part;
        private CallbackFailure(Enum<?> part, Throwable failure) {
            super(part.name(),failure);
            this.part = part.name();
        }
        public String part() { return part; }
    }

    static void checkRender(Enum<?> part) {
        if (part == LayoutPart.PLATE || part == FormPart.THUMB)
            throw new IllegalArgumentException(part+" uses a fixed mask. Set fill with style(part, (s, state) -> s.fill(rgb))");
    }

    boolean renders(P part) { return renders.containsKey(part); }

    public boolean has(P part) { return styles.containsKey(part) || renders.containsKey(part); }

    Style apply(P part, S state, Style.Builder base) {
        var change = styles.get(part);
        return (change == null ? base : change.apply(base,state)).build();
    }

    public Style style(Theme theme, P part, S state) {
        return style(theme,part,state,Text.plain("Leave"));
    }

    private static ControlState buttonState(Text text) {
        return ControlState.builder(text).enabled(true).clickable(true).build();
    }

    public Style style(Theme theme, P part, S state, Text label) {
        var defaults = Style.builder();
        Enum<?> key = part;
        if (key == LayoutPart.PLATE) defaults.fill(theme.background()).border(theme.border()).radius(7);
        if (button(key)) {
            defaults = buttonDefaults(theme);
            defaults = theme.partStyle(ButtonPart.BODY,defaults,buttonState(label))
                    .width(108).height(key == LayoutPart.LEAVE ? 20 : 15);
        }
        if (key == FormPart.TOGGLE || key == FormPart.CHOICE) defaults.width(278).height(20);
        return style(theme,part,state,defaults);
    }

    /** Use the native slot's dimensions and palette as the starting point. */
    public Style style(Theme theme, P part, S state, Style.Builder defaults) {
        return apply(part,state,theme.partStyle(part,defaults,state));
    }

    private static Style.Builder buttonDefaults(Theme theme) {
        return Style.builder().fill(theme.accent()).textColor(theme.surface()).bold(true)
                .radius(4).border(theme.border()).textAlign(Node.Alignment.CENTER);
    }

    private static boolean button(Enum<?> key) {
        return key == LayoutPart.LEAVE || key == FormPart.SUBMIT;
    }

    public Node<A> button(BuildScope scope, P part, S state, Style style, Node<A> original, Text name) {
        var theme = scope.theme();
        var content = original;
        var control = buttonState(name);
        if (theme.has(ButtonPart.LABEL)) {
            var type = theme.partStyle(ButtonPart.LABEL,Style.builder(),control).build();
            var label = type.equals(EMPTY) ? content : Node.box(type,content);
            content = theme.replace(ButtonPart.LABEL,new RenderContext<>(scope,control,label));
        }
        var aligned = Node.align(Objects.requireNonNullElse(style.textAlign(),Node.Alignment.CENTER),
                Node.Alignment.CENTER,content);
        var box = Node.box(style,aligned);
        var result = button(scope,part,state,control,box);
        if (content == original && result == box && style.equals(buttonDefaults(theme)
                .width(108).height((Enum<?>)part == LayoutPart.LEAVE ? 20 : 15).build())) return null;
        return result;
    }

    /** Native slots share the body and slot callbacks even when their label rows differ. */
    public Node<A> button(BuildScope scope, P part, S state, ControlState control, Node.Box<A> box) {
        var body = scope.theme().replace(ButtonPart.BODY,new RenderContext<>(scope,control,box));
        return node(scope,part,state,EMPTY,body);
    }

    public Node<A> node(BuildScope scope, P part, S state, Style style, Node<A> content) {
        Node<A> styled = style.equals(EMPTY) ? content : Node.box(style,content);
        var render = renders.get(part);
        var ctx = new RenderContext<>(scope,state,styled);
        Node<A> result = render == null ? scope.theme().replace(part,ctx) : Objects.requireNonNull(render.apply(ctx));
        return result instanceof Node.Label<A> label ? label.overflow(Node.Overflow.ELLIPSIS) : result;
    }

    public boolean custom(Theme theme, P part) { return has(part) || theme.has(part)
            || button(part) && theme.styles(ButtonPart.class)
            || (Enum<?>)part == FormPart.TOGGLE && theme.styles(TogglePart.class); }

    static void require(Enum<?> part, Style actual, Style.Builder supported, String options) {
        if (!actual.equals(supported.build()))
            throw new IllegalArgumentException(part+" has a fixed framework slot. Use only "+options+". Received "+actual);
    }

    public static void slot(Enum<?> part, Style s, int width, int height) {
        int w = s.width() == 0 ? width : s.width();
        int h = s.height() == 0 ? height : s.height();
        if ((long)Math.max(s.width(),s.minWidth()) + s.marginLeft() + s.marginRight() > width
                || (long)Math.max(s.height(),s.minHeight()) + s.marginTop() + s.marginBottom() > height
                || (long)s.paddingLeft()+s.paddingRight() >= w
                || (long)s.paddingTop()+s.paddingBottom()+(s.fontSize()==null ? 8 : s.fontSize().pixels()) > h)
            throw new IllegalArgumentException(part+" exceeds "+width+"x"+height+". Reduce size, margins or padding");
    }

    public static Style plate(Style s) {
        require(LayoutPart.PLATE,s,Style.builder().fill(s.fill()).border(s.border()).borderWidth(s.borderWidth())
                .topLeftRadius(s.topLeftRadius()).topRightRadius(s.topRightRadius())
                .bottomLeftRadius(s.bottomLeftRadius()).bottomRightRadius(s.bottomRightRadius())
                .shadowColor(s.shadowColor()).shadowOffsetX(s.shadowOffsetX()).shadowOffsetY(s.shadowOffsetY())
                .shadow(s.shadow()),"fill, border, borderWidth, corner radii and shadow");
        if (Math.max(Math.max(s.topLeftRadius(),s.topRightRadius()),Math.max(s.bottomLeftRadius(),s.bottomRightRadius())) > 7)
            throw new IllegalArgumentException("PLATE radius exposes the focus outline. Use radii 0..7");
        if (s.shadow() && (Math.abs(s.shadowOffsetX()) > 4 || Math.abs(s.shadowOffsetY()) > 4))
            throw new IllegalArgumentException("PLATE shadow exceeds the native gutter. Use offsets within -4..4");
        return s;
    }
}
