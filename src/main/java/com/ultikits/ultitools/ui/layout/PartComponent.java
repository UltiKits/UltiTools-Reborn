package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** Immutable component with typed parts. Each registration returns a copy. The last registration
 * of each kind for a part wins. Callbacks must be pure as layout can repeat them.
 * <pre>{@code
 * enum Dot implements Part<Boolean> { MARK }
 * var dot = PartComponent.<String, Dot, Boolean>builder("dot")
 *     .packed((scope, parts) -> parts.part(Dot.MARK, true, true,
 *         Style.builder().fill(scope.theme().accent()).build(), Node.space(4, 4)))
 *     .plain(scope -> Controls.button(Text.plain("Dot"), "dot")).build();
 * }</pre>
 * @since 7.15.0 */
@ApiStatus.Experimental
public final class PartComponent<A, P extends Enum<P> & Part<S>, S> implements UiComponent<A> {
    private final Function<LayoutContext<A, P, S>, Node<A>> layout;
    private final P group;
    private final BiFunction<BuildScope, List<Node<A>>, Node<A>> secondary;
    private final String key;
    private final Text hint;
    private final boolean targets;
    private final boolean formSlot;
    private final boolean customPlain;
    private final boolean repeated;
    private final boolean arrangeable;
    private final BiFunction<BuildScope, List<Node<A>>, Node<A>> items;
    private final String name;
    private final BiFunction<BuildScope, PartComponent<A, P, S>, Node<A>> packed;
    private final BiFunction<BuildScope, PartComponent<A,P,S>, Node<A>> plain;
    private final Map<P, BiFunction<Style.Builder, S, Style.Builder>> styles;
    private final Map<P, Function<RenderContext<A, S>, Node<A>>> replacements;
    private static final Style EMPTY = Style.builder().build();

    private PartComponent(Builder<A, P, S> b) {
        name = b.name;
        group = b.group;
        secondary = b.secondary;
        key = b.key;
        hint = b.hint;
        targets = b.targets;
        formSlot = b.formSlot;
        customPlain = b.customPlain;
        repeated = b.repeated;
        arrangeable = b.arrangeable;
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
        private P group;
        private BiFunction<BuildScope, List<Node<A>>, Node<A>> secondary;
        private String key;
        private Text hint;
        private boolean targets;
        private boolean formSlot;
        private boolean customPlain;
        private boolean repeated;
        private boolean arrangeable;
        private BiFunction<BuildScope, List<Node<A>>, Node<A>> items;
        private BiFunction<BuildScope, PartComponent<A, P, S>, Node<A>> packed;
        private BiFunction<BuildScope, PartComponent<A,P,S>, Node<A>> plain;
        private final Map<P, BiFunction<Style.Builder, S, Style.Builder>> styles = new HashMap<>();
        private final Map<P, Function<RenderContext<A, S>, Node<A>>> replacements = new HashMap<>();

        private Function<LayoutContext<A, P, S>, Node<A>> layout;

        /** Enables key and hint for builders that bind actions through target.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A,P,S> targets() { targets = true; return this; }

        /** Enables layout for components that call arrange, including deferred item layouts.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A,P,S> arrangeable() { arrangeable = true; return this; }

        /** Enables items for components calling arrangeItems from their packed builder.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A, P, S> repeated() { repeated = true; return this; }

        /** Declares the secondary collection arranged by items(part, callback).
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A,P,S> group(P part) { group = part; return this; }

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
            return plain((scope, parts) -> layout.apply(scope));
        }

        /** Plain layout with access to target keys and hints.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A,P,S> plain(BiFunction<BuildScope, PartComponent<A,P,S>, Node<A>> layout) {
            plain = layout;
            return this;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public PartComponent<A, P, S> build() { return new PartComponent<>(this); }
    }

    private Builder<A, P, S> copy() {
        var b = PartComponent.<A, P, S>builder(name).packed(packed).plain(plain);
        b.layout = layout;
        b.group = group;
        b.secondary = secondary;
        b.key = key;
        b.hint = hint;
        b.targets = targets;
        b.formSlot = formSlot;
        b.customPlain = customPlain;
        b.repeated = repeated;
        b.arrangeable = arrangeable;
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
     * target where they overlap. Disabled parts suppress nested actions. Supply plain(scope -> ...) for added actions.
     * Checkbox and radio captions use their measured width. Replacements without an intrinsic
     * width, such as a row with a fill child, occupy the space left after the mark.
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
        return new Slot<>(this, name + "." + part.name(), enabled, scope ->
                resolvedPart(part, state, enabled, resolve(scope, part, state, defaults), content));
    }

    /** Resolves dimensions and other properties before positioning a part.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public Style resolve(BuildScope scope, P part, S state, Style defaults) {
        return resolve(scope, part, state, defaults, false);
    }

    private Style resolve(BuildScope scope, P part, S state, Style defaults, boolean graphic) {
        return checked(part.name(), () -> {
            var base = defaults.toBuilder();
            if (formSlot && part == ButtonPart.BODY) base.radius(0);
            var style = Objects.requireNonNull(scope.theme().partStyle(part, base, state));
            if (formSlot && part == ButtonPart.BODY) style.width(scope.width()).height(20);
            var change = styles.get(part);
            if (change == null) return style.build();
            var before = graphic ? style.build() : null;
            var result = Objects.requireNonNull(change.apply(style, state), "style returned null").build();
            if (graphic) checkTypography(before, result, defaults.textColor() != null);
            return result;
        });
    }

    /** A graphic has no label. Some graphics use textColor as their tint.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public Style graphic(BuildScope scope, P part, S state, Style defaults) {
        return resolve(scope, part, state, defaults, !replaces(part));
    }

    private static void checkTypography(Style before, Style after, boolean tint) {
        if (after.fontSize() != before.fontSize() || !Objects.equals(after.bold(), before.bold())
                || !tint && !Objects.equals(after.textColor(), before.textColor())) {
            throw new IllegalArgumentException("Graphic has no text. Use fill for the background or render a label before setting typography");
        }
    }

    /** Applies the parent typography before theme and per-label edits.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static Style.Builder inherit(Style.Builder label, Style parent) {
        if (parent.textColor() != null) label.textColor(parent.textColor());
        if (parent.fontSize() != null) label.fontSize(parent.fontSize());
        if (parent.bold() != null) label.bold(parent.bold());
        return label;
    }

    /** Builds a part with an already resolved style.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public Node<A> resolvedPart(P part, S state, boolean enabled, Style style, Node<A> content) {
        Node<A> styled = style.equals(EMPTY) ? content : Node.box(style, content);
        var replacement = replacements.get(part);
        return new Slot<>(this, name + "." + part.name(), enabled, scope -> {
            var context = new RenderContext<>(scope, state, styled);
            if (replacement == null) return checked(part.name(), () -> scope.theme().replace(part, context));
            var node = checked(part.name(), () -> replacement.apply(context));
            return customPlain || node == styled ? node : new Replacement<>(replacement.getClass(), part.getDeclaringClass().getSimpleName() + "." + part, List.of(styled), node);
        });
    }

    /** Supplied by the framework to render callbacks.
     * Example: {@code toggle.render(TogglePart.LABEL, ctx -> Node.row(1, ctx.content()))}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class RenderContext<A, S> {
        private final BuildScope scope;
        private final S state;
        private final Node<A> content;

        RenderContext(BuildScope scope, S state, Node<A> content) {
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

    /** Layout inputs for one item or the whole control. Example:
     * {@code radio.layout(ctx -> ctx.wrapBody(Node.row(2, ctx.get(RadioPart.LABEL), ctx.get(RadioPart.MARK))))}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class LayoutContext<A, P, S> {
        private final BuildScope scope;
        private final S state;
        private final Map<P, Node<A>> nodes;
        private final Function<Node<A>, Node<A>> body;

        private LayoutContext(BuildScope scope, S state, Map<P, Node<A>> nodes, Function<Node<A>, Node<A>> body) {
            this.scope = scope;
            this.state = state;
            this.nodes = Map.copyOf(nodes);
            this.body = body;
        }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public BuildScope scope() { return scope; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public S state() { return state; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Node<A> get(P part) { return Objects.requireNonNull(nodes.get(part), String.valueOf(part)); }
        /** Applies the original BODY style and renderer. Returns content unchanged for controls without a body.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Node<A> wrapBody(Node<A> content) { return body.apply(content); }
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
    public Node<A> arrangeItems(BuildScope scope, boolean enabled, List<Node<A>> nodes, java.util.function.Supplier<Node<A>> defaults) {
        return items == null ? defaults.get() : arranged("items", enabled, nodes, items, () -> items.apply(scope, List.copyOf(nodes)));
    }

    /** Rearranges or omits parts inside the component's action boundary.
     * Tabs and radio apply layout per choice. Quantity bars apply it to the entire bar,
     * with CELL containing the result of items. Use items to arrange the choices or cells.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public PartComponent<A, P, S> layout(Function<LayoutContext<A, P, S>, Node<A>> change) {
        if (!arrangeable) throw new IllegalArgumentException(name + ".layout requires builder.arrangeable() and a call to arrange");
        var b = copy();
        b.layout = Objects.requireNonNull(change);
        return b.build();
    }

    /** Component authors supply the available parts and a lazy default layout.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public Node<A> arrange(BuildScope scope, S state, boolean enabled, Map<P, Node<A>> parts,
                           java.util.function.Supplier<Node<A>> defaults) {
        return arrange(scope, state, enabled, parts, Function.identity(), defaults);
    }

    /** Supplies a reusable body wrapper for LayoutContext.wrapBody.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public Node<A> arrange(BuildScope scope, S state, boolean enabled, Map<P, Node<A>> parts,
                           Function<Node<A>, Node<A>> body, java.util.function.Supplier<Node<A>> defaults) {
        return layout == null ? defaults.get() : arranged("layout", enabled, parts.values(), layout,
                () -> layout.apply(new LayoutContext<>(scope, state, parts, body)));
    }

    private Node<A> arranged(String operation, boolean enabled, java.util.Collection<Node<A>> originals,
                             Object source, java.util.function.Supplier<Node<A>> callback) {
        Node<A> node = checked(operation, callback);
        Node<A> result = customPlain ? node : new Replacement<>(source.getClass(), name + "." + operation, List.copyOf(originals), node);
        return enabled ? result : new Slot<>(this, name, false, ignored -> result);
    }

    private <T> T checked(String path, java.util.function.Supplier<T> callback) {
        try {
            return Objects.requireNonNull(callback.get(), "callback returned null");
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(name + "." + path + ": " + e.getMessage(), e);
        }
    }

    String name() { return name; }

    /** Supplies a complete plain alternative, including any added actions.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public PartComponent<A,P,S> plain(Function<BuildScope,Node<A>> view) {
        var b = copy().plain(view);
        b.customPlain = true;
        return b.build();
    }

    PartComponent<A,P,S> inFormSlot() {
        var b = copy();
        b.formSlot = true;
        return b.build();
    }

    private void requireTargets(String option) {
        if (!targets) throw new IllegalArgumentException(name + "." + option
                + " needs a target. Set it on each interactive entry or wrap the view in Node.target");
    }

    /** Sets the stable key prefix for a control's targets.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public PartComponent<A,P,S> key(String value) {
        requireTargets("key");
        if (value.isBlank()) throw new IllegalArgumentException(name + ".key requires a nonblank identifier");
        var b = copy();
        b.key = value;
        return b.build();
    }

    /** Sets the hover hint for the control's targets.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public PartComponent<A,P,S> hint(Text value) {
        var b = copy();
        requireTargets("hint");
        b.hint = Objects.requireNonNull(value);
        return b.build();
    }

    /** Binds a single action using the configured key and hint, if any.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public Node<A> target(Text title, A action, Node<A> child) {
        return target(title, action, child, "", null);
    }

    /** Binds an action with an optional key suffix. Pass a repeat label for a default
     * component.label prefix, or null for no automatic key. An explicit key replaces the prefix.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public Node<A> target(Text title, A action, Node<A> child, String suffix, @Nullable String repeatLabel) {
        String fallback = repeatLabel == null ? null : name + "." + repeatLabel;
        String prefix = key == null ? fallback : key;
        String id = prefix == null || suffix.isEmpty() ? prefix : prefix + "." + suffix;
        return action == null && hint == null ? child :
                action == null ? Node.hover(title, hint, child).key(id) : Node.target(title, action, child).hint(hint).key(id);
    }

    /** Arranges a secondary group of items.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public PartComponent<A,P,S> items(P part, BiFunction<BuildScope,List<Node<A>>,Node<A>> change) {
        if (part != group || group == null) throw new IllegalArgumentException(name + ".items cannot arrange " + part
                + "; use items(callback) for the primary collection");
        var b = copy();
        b.secondary = Objects.requireNonNull(change);
        return b.build();
    }

    /** Returns the custom arrangement of a secondary group, if any.
     * @since 7.15.0 */
    @ApiStatus.Experimental public BiFunction<BuildScope,List<Node<A>>,Node<A>> group(P part) {
        if (part != group || secondary == null) return null;
        return (scope, nodes) -> arranged("items." + part, true, nodes, secondary, () -> secondary.apply(scope, nodes));
    }

    /** Reports an explicit content replacement.
     * @since 7.15.0 */
    @ApiStatus.Experimental public boolean replaces(P part) { return replacements.containsKey(part); }

    /** Rejects explicit overrides for an unavailable part. Theme defaults may be shared across views.
     * @since 7.15.0 */
    @ApiStatus.Experimental public void unavailable(P part, String reason) {
        if (styles.containsKey(part) || replaces(part))
            throw new IllegalArgumentException(name + "." + part + " is unavailable: " + reason);
    }

    /** Whether the default placement is replaced.
     * @since 7.15.0 */
    @ApiStatus.Experimental public boolean rearranges() { return items != null || layout != null || secondary != null; }


    /** True when a callback is registered locally or in the current theme.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public boolean customized(BuildScope scope, Class<P> type) {
        return rearranges() || !styles.isEmpty() || !replacements.isEmpty() || scope.theme().styles(type);
    }

    // Retain the exact original subtree so wrapping it does not warn about pre-existing actions.
    record Replacement<A>(Class<?> source, String path, List<Node<A>> originals, Node<A> result) implements UiComponent<A> {
        private static final ClassValue<java.util.Set<String>> WARNED = new ClassValue<>() {
            @Override protected java.util.Set<String> computeValue(Class<?> type) {
                return java.util.concurrent.ConcurrentHashMap.newKeySet();
            }
        };

        @Override public Node<A> build(BuildScope scope) { return result; }

        boolean original(Node<A> node) {
            return originals.stream().anyMatch(item -> item == node);
        }

        void warn() {
            if (WARNED.get(source).add(path)) {
                System.getLogger(PartComponent.class.getName()).log(System.Logger.Level.WARNING,
                        path + " (" + source.getNestHost().getName() + ") adds an action. Supply .plain(scope -> ...) for players without the pack.");
            }
        }
    }

    record Slot<A>(PartComponent<A, ?, ?> owner, String path, boolean enabled, Function<BuildScope, Node<A>> layout) implements UiComponent<A> {
        @Override public Node<A> build(BuildScope scope) { return layout.apply(scope); }
    }

    /** @since 7.15.0 */
    @Override @ApiStatus.Experimental public Node<A> build(BuildScope scope) { return packed.apply(scope, this); }
    /** @since 7.15.0 */
    @Override @ApiStatus.Experimental public Node<A> buildPlain(BuildScope scope) { return plain.apply(scope, this); }
}
