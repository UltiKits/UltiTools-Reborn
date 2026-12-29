package com.ultikits.ultitools.ui.layout;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.jetbrains.annotations.ApiStatus;

/** Immutable component with typed parts. Each registration returns a copy. The last registration
 * of each kind for a part wins. Callbacks must be pure as layout can repeat them.
 * <pre>{@code
 * enum Dot implements Part<Boolean> { MARK }
 * var dot = PartComponent.<String, Dot, Boolean>builder("dot")
 *     .packed((scope, parts) -> parts.part(Dot.MARK, true, true,
 *         Style.builder().fill(scope.theme().accent()).build(), new Node.Space<>(4, 4)))
 *     .plain(scope -> Node.button(Text.plain("Dot"), "dot")).build();
 * }</pre>
 * @since 7.15.0 */
@ApiStatus.Experimental
public final class PartComponent<A, P extends Enum<P> & Part<S>, S> implements UiComponent<A> {
    private final BiFunction<BuildScope, Parts<A, P>, Node<A>> layout;
    private final boolean repeated;
    private final BiFunction<BuildScope, List<Node<A>>, Node<A>> items;
    private final String name;
    private final BiFunction<BuildScope, PartComponent<A, P, S>, Node<A>> packed;
    private final Function<BuildScope, Node<A>> plain;
    private final Map<P, BiFunction<Style.Builder, S, Style.Builder>> styles;
    private final Map<P, Function<RenderContext<A, S>, Node<A>>> replacements;

    private PartComponent(Builder<A, P, S> b) {
        name = b.name;
        repeated = b.repeated;
        items = b.items;
        layout = b.layout;
        packed = Objects.requireNonNull(b.packed, "packed");
        plain = Objects.requireNonNull(b.plain, "plain");
        styles = Map.copyOf(b.styles);
        replacements = Map.copyOf(b.replacements);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A, P extends Enum<P> & Part<S>, S> Builder<A, P, S> builder(String name) {
        return new Builder<>(name);
    }

    /** Defines both resource-pack and plain layouts.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Builder<A, P extends Enum<P> & Part<S>, S> {
        private final String name;
        private boolean repeated;
        private BiFunction<BuildScope, List<Node<A>>, Node<A>> items;

        /** Enables items for components calling arrangeItems from their packed builder.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A, P, S> repeated() { repeated = true; return this; }
        private BiFunction<BuildScope, PartComponent<A, P, S>, Node<A>> packed;
        private Function<BuildScope, Node<A>> plain;
        private final Map<P, BiFunction<Style.Builder, S, Style.Builder>> styles = new HashMap<>();
        private final Map<P, Function<RenderContext<A, S>, Node<A>>> replacements = new HashMap<>();

        private BiFunction<BuildScope, Parts<A, P>, Node<A>> layout;

        private Builder(String name) { this.name = Objects.requireNonNull(name); }

        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A, P, S> packed(BiFunction<BuildScope, PartComponent<A, P, S>, Node<A>> layout) {
            packed = layout;
            return this;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A, P, S> plain(Function<BuildScope, Node<A>> layout) {
            plain = layout;
            return this;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public PartComponent<A, P, S> build() { return new PartComponent<>(this); }
    }

    private Builder<A, P, S> copy() {
        var b = PartComponent.<A, P, S>builder(name).packed(packed).plain(plain);
        b.layout = layout;
        b.repeated = repeated;
        b.items = items;
        b.styles.putAll(styles);
        b.replacements.putAll(replacements);
        return b;
    }

    /** Adjusts a fresh builder initialized with the component defaults and theme changes.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public PartComponent<A, P, S> style(P part, BiFunction<Style.Builder, S, Style.Builder> change) {
        var b = copy();
        b.styles.put(part, change);
        return b.build();
    }

    /** Replaces a part. Return ctx.content() to retain the styled default. A nested target wins over the outer
     * target where they overlap. Disabled parts suppress nested actions. Plain layout is unchanged.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public PartComponent<A, P, S> render(P part, Function<RenderContext<A, S>, Node<A>> render) {
        var b = copy();
        b.replacements.put(part, render);
        return b.build();
    }

    /** Component authors call this from the packed layout for each occurrence of a part.
     * Use an empty style for unboxed content. The parent layout determines the available space.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public Node<A> part(P part, S state, boolean enabled, Style defaults, Node<A> content) {
        return new Slot<>(name + "." + part.name(), enabled, scope ->
                resolvedPart(part, state, enabled, resolve(scope, part, state, defaults), content));
    }

    /** Resolves dimensions and other properties before positioning a part.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public Style resolve(BuildScope scope, P part, S state, Style defaults) {
        var style = scope.theme().partStyle(part, defaults.toBuilder(), state);
        var change = styles.get(part);
        return (change == null ? style : change.apply(style, state)).build();
    }

    /** Builds a part with an already resolved style.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public Node<A> resolvedPart(P part, S state, boolean enabled, Style style, Node<A> content) {
        Node<A> styled = style.equals(EMPTY) ? content : Node.box(style, content);
        var replacement = replacements.get(part);
        return new Slot<>(name + "." + part.name(), enabled, scope -> replacement == null ? styled :
                replacement.apply(new RenderContext<>(scope, state, styled)));
    }

    /** Supplied by the framework to render callbacks.
     * Example: {@code toggle.render(TogglePart.LABEL, ctx -> Node.row(1, ctx.content()))}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class RenderContext<A, S> {
        private final BuildScope scope;
        private final S state;
        private final Node<A> content;

        private RenderContext(BuildScope scope, S state, Node<A> content) {
            this.scope = scope;
            this.state = state;
            this.content = content;
        }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public BuildScope scope() { return scope; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public S state() { return state; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Node<A> content() { return content; }
    }

    /** Typed lookup for a layout, e.g. {@code parts.get(TogglePart.LABEL)}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public interface Parts<A, P> {
        /** @since 7.15.0 */
        @ApiStatus.Experimental Node<A> get(P part);
    }

    /** Arranges styled, action-bound nodes in source order. Wrap children in Node.fill for equal row widths.
     * Example: {@code Controls.tabs(names, 0, i -> i).items((scope, nodes) -> Node.column(4, nodes))}.
     * @throws IllegalArgumentException if this component has no repeated items
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public PartComponent<A, P, S> items(BiFunction<BuildScope, List<Node<A>>, Node<A>> change) {
        if (!repeated) throw new IllegalArgumentException(name + " has no repeated items");
        var b = copy();
        b.items = Objects.requireNonNull(change);
        return b.build();
    }

    /** Component authors pass styled items with actions attached, before default spacing or fill.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public Node<A> arrangeItems(BuildScope scope, List<Node<A>> nodes, java.util.function.Supplier<Node<A>> defaults) {
        return items == null ? defaults.get() : items.apply(scope, List.copyOf(nodes));
    }

    /** Rearranges or omits parts inside the component's action boundary.
     * Tabs and radio apply layout per choice. Quantity bars apply it to the entire bar,
     * with CELL containing the result of items. Use items to arrange the choices or cells.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public PartComponent<A, P, S> layout(BiFunction<BuildScope, Parts<A, P>, Node<A>> change) {
        var b = copy();
        b.layout = Objects.requireNonNull(change);
        return b.build();
    }

    /** Component authors supply the available parts and a lazy default layout.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public Node<A> arrange(BuildScope scope, boolean enabled, Map<P, Node<A>> parts,
                            java.util.function.Supplier<Node<A>> defaults) {
        if (layout == null) return defaults.get();
        Node<A> result = layout.apply(scope, Map.copyOf(parts)::get);
        return enabled ? result : new Slot<>(name, false, ignored -> result);
    }

    /** True when a callback is registered locally or in the current theme.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public boolean customized(BuildScope scope, Class<P> type) {
        return items != null || layout != null || !styles.isEmpty() || !replacements.isEmpty() || scope.theme().styles(type);
    }

    private static final Style EMPTY = Style.builder().build();

    record Slot<A>(String path, boolean enabled, Function<BuildScope, Node<A>> layout) implements UiComponent<A> {
        @Override public Node<A> build(BuildScope scope) { return layout.apply(scope); }
    }

    /** @since 7.15.0 */
    @Override @ApiStatus.Experimental public Node<A> build(BuildScope scope) { return packed.apply(scope, this); }
    /** @since 7.15.0 */
    @Override @ApiStatus.Experimental public Node<A> buildPlain(BuildScope scope) { return plain.apply(scope); }
}
