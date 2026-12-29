package com.ultikits.ultitools.ui.layout;

import java.util.HashMap;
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
    private final String name;
    private final BiFunction<BuildScope, PartComponent<A, P, S>, Node<A>> packed;
    private final Function<BuildScope, Node<A>> plain;
    private final Map<P, BiFunction<Style.Builder, S, Style.Builder>> styles;
    private final Map<P, Function<S, Node<A>>> replacements;

    private PartComponent(Builder<A, P, S> b) {
        name = b.name;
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
        private BiFunction<BuildScope, PartComponent<A, P, S>, Node<A>> packed;
        private Function<BuildScope, Node<A>> plain;
        private final Map<P, BiFunction<Style.Builder, S, Style.Builder>> styles = new HashMap<>();
        private final Map<P, Function<S, Node<A>>> replacements = new HashMap<>();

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

    /** Replaces the entire part, bypassing its styles. A nested target wins over the outer
     * target where they overlap. Disabled parts suppress nested actions. Plain layout is unchanged.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public PartComponent<A, P, S> render(P part, Function<S, Node<A>> render) {
        var b = copy();
        b.replacements.put(part, render);
        return b.build();
    }

    /** Component authors call this from the packed layout for each occurrence of a part.
     * Use an empty style for unboxed content. The parent layout determines the available space.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public Node<A> part(P part, S state, boolean enabled, Style defaults, Node<A> content) {
        String path = name + "." + part.name();
        return new Slot<>(path, enabled, scope -> {
            var replacement = replacements.get(part);
            if (replacement != null) return Objects.requireNonNull(replacement.apply(state), path);
            var style = scope.theme().partStyle(part, defaults.toBuilder(), state);
            var change = styles.get(part);
            Style result = (change == null ? style : change.apply(style, state)).build();
            return result.equals(EMPTY) ? content : Node.box(result, content);
        });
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
