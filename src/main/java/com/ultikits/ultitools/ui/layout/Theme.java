package com.ultikits.ultitools.ui.layout;

import java.util.function.Function;
import com.ultikits.ultitools.ui.layout.PartComponent.RenderContext;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BiFunction;
import lombok.EqualsAndHashCode;
import lombok.ToString;
import org.jetbrains.annotations.ApiStatus;

/** Semantic colors as 24-bit RGB values (0xRRGGBB). The builder starts with the light palette.
 * @since 7.15.0 */
@ApiStatus.Experimental
@EqualsAndHashCode
@ToString
public final class Theme {
    /** @since 7.15.0 */
    @ApiStatus.Experimental public static final Theme LIGHT = builder().build();
    /** @since 7.15.0 */
    @ApiStatus.Experimental public static final Theme DARK = builder()
            .background(0x141D30).surface(0x212E46).border(0x445777).text(0xF1F6FF).muted(0xAEC1DA)
            .accent(0x50DBC9).success(0x73D99F).warning(0xFFCA68).danger(0xFF8896).info(0x88BBFF)
            .build();

    private final boolean followServer;
    private final int background;
    private final int surface;
    private final int border;
    private final int text;
    private final int muted;
    private final int accent;
    private final int success;
    private final int warning;
    private final int danger;
    private final int info;

    private final Map<Enum<?>, BiFunction<Style.Builder, ?, Style.Builder>> styles;

    private final Map<Enum<?>,Function<?,?>> renders;

    boolean renders(Enum<?> key) { return renders.containsKey(key); }

    boolean has(Enum<?> key) { return styles.containsKey(key) || renders.containsKey(key); }

    // Theme replacements cannot create page actions. The supplied content retains the page action type.
    @SuppressWarnings("unchecked")
    <A,S> Node<A> replace(Enum<?> key, RenderContext<A,S> ctx) {
        var render = (Function<RenderContext<A,S>,Node<A>>) renders.get(key);
        return render == null ? ctx.content() : java.util.Objects.requireNonNull(render.apply(ctx));
    }

    // Only Builder.style writes entries. An enum key fixes exactly one state type.
    @SuppressWarnings("unchecked")
    <S, P extends Enum<P> & Part<S>> Style.Builder partStyle(P key, Style.Builder defaults, S state) {
        var change = (BiFunction<Style.Builder, S, Style.Builder>) styles.get(key);
        return change == null ? defaults : change.apply(defaults, state);
    }

    boolean styles(Class<?> type) {
        return styles.keySet().stream().anyMatch(key -> key.getDeclaringClass() == type)
                || renders.keySet().stream().anyMatch(key -> key.getDeclaringClass() == type);
    }

    private Theme(Builder b) {
        followServer = b.followServer;
        styles = Map.copyOf(b.styles);
        renders = Map.copyOf(b.renders);
        background = b.background;
        surface = b.surface;
        border = b.border;
        text = b.text;
        muted = b.muted;
        accent = b.accent;
        success = b.success;
        warning = b.warning;
        danger = b.danger;
        info = b.info;
        LayoutChecks.rgb(background, "background");
        LayoutChecks.rgb(surface, "surface");
        LayoutChecks.rgb(border, "border");
        LayoutChecks.rgb(text, "text");
        LayoutChecks.rgb(muted, "muted");
        LayoutChecks.rgb(accent, "accent");
        LayoutChecks.rgb(success, "success");
        LayoutChecks.rgb(warning, "warning");
        LayoutChecks.rgb(danger, "danger");
        LayoutChecks.rgb(info, "info");
    }

    /**
     * Use the operator's component palette when any valid dialog-panel.colors entry is present.
     * Otherwise use the supplied colors. Part styles and renderers are retained in both cases.
     * A fixed theme always wins over operator colors. An unset dialog inherits the latest layout
     * in its UiPage, or the component default before the first layout. Standalone defaults are unchanged.
     * Before display, color getters and toBuilder() describe the fallback. At display time use
     * the resolved BuildScope.theme(). Equality includes the policy as well as the fallback.
     * Example: {@code builder.theme(Theme.serverOr(Theme.DARK))}.
     * @since 7.16.0
     */
    @ApiStatus.Experimental
    public static Theme serverOr(Theme fallback) {
        var copy = java.util.Objects.requireNonNull(fallback, "fallback").toBuilder();
        copy.followServer = true;
        return copy.build();
    }

    /** Resolve once per display, before invoking component callbacks.
     * @since 7.16.0 */
    @ApiStatus.Internal
    @ApiStatus.Experimental
    public Theme resolve(Theme configured) {
        if (!followServer) return this;
        var copy = configured == null ? toBuilder() : configured.toBuilder();
        copy.followServer = false;
        copy.styles.putAll(styles);
        copy.renders.putAll(renders);
        return copy.build();
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public static Builder builder() { return new Builder(); }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public Builder toBuilder() { return new Builder(this); }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public int background() { return background; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int surface() { return surface; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int border() { return border; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int text() { return text; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int muted() { return muted; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int accent() { return accent; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int success() { return success; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int warning() { return warning; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int danger() { return danger; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int info() { return info; }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Builder {
        private final Map<Enum<?>,Function<?,?>> renders = new HashMap<>();
        private boolean followServer;
        private int background = 0xEAF1F7;
        private int surface = 0xFFFFFF;
        private int border = 0xBFD0E3;
        private int text = 0x243651;
        private int muted = 0x596F8A;
        private int accent = 0x09796F;
        private int success = 0x147447;
        private int warning = 0x955700;
        private int danger = 0xB33142;
        private int info = 0x245BA6;

        private final Map<Enum<?>, BiFunction<Style.Builder, ?, Style.Builder>> styles = new HashMap<>();

        /** Sets the default for this component part before instance styling. Last registration wins.
         * Example: {@code Theme.LIGHT.toBuilder().style(TogglePart.THUMB, (s, st) -> s.radius(0)).build()}.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public <S, P extends Enum<P> & Part<S>> Builder style(P part, BiFunction<Style.Builder, S, Style.Builder> change) {
            styles.put(part, change);
            return this;
        }


        /** Theme-wide content, overridden by instance renderers.
         * For titles, buttons, button labels and exits, return or wrap {@code ctx.content()} to keep
         * the styled part. Returning a new node replaces the entire part, including its style.
         * Example:
         * {@code builder.render(LayoutPart.TITLE, c -> c.content())}.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public <S,P extends Enum<P> & Part<S>> Builder render(P part, Function<RenderContext<Void,S>,Node<Void>> fn) {
            PageParts.checkRender(part);
            renders.put(part, java.util.Objects.requireNonNull(fn));
            return this;
        }

        private Builder() {}

        private Builder(Theme source) {
            followServer = source.followServer;
            styles.putAll(source.styles);
            renders.putAll(source.renders);
            background = source.background;
            surface = source.surface;
            border = source.border;
            text = source.text;
            muted = source.muted;
            accent = source.accent;
            success = source.success;
            warning = source.warning;
            danger = source.danger;
            info = source.info;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder background(int value) { background = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder surface(int value) { surface = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder border(int value) { border = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder text(int value) { text = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder muted(int value) { muted = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder accent(int value) { accent = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder success(int value) { success = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder warning(int value) { warning = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder danger(int value) { danger = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder info(int value) { info = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Theme build() { return new Theme(this); }
    }
}
