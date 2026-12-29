package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;

/**
 * A hover hint for otherwise passive content. For a clickable card use its own hint.
 * <pre>{@code
 * Node<String> help = Tooltip.of(Text.plain("Help"), Text.plain("Pick one"),
 *         Node.text(Text.plain("?")));
 * }</pre>
 * @since 7.15.0
 */
@ApiStatus.Experimental
public final class Tooltip<A> extends DataComponent<A, TooltipPart, Text, Tooltip<A>> {
    private final Text name;
    private final Text hint;
    private final Node<A> child;

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> Tooltip<A> of(Text name, Text hint, Node<A> child) {
        return new Tooltip<>(name, hint, child);
    }

    private Tooltip(Tooltip<A> source, Edits<A, TooltipPart, Text> edits) {
        super(edits);
        name = source.name;
        hint = source.hint;
        child = source.child;
    }

    @Override protected Tooltip<A> copy(Edits<A, TooltipPart, Text> edits) {
        return new Tooltip<>(this, edits);
    }

    private Tooltip(Text name, Text hint, Node<A> child) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(hint, "hint");
        Objects.requireNonNull(child, "child");
        this.name = name;
        this.hint = hint;
        this.child = child;
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public Text name() { return name; }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public Text hint() { return hint; }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public Node<A> child() { return child; }

    /** @since 7.15.0 */
    @Override
    @ApiStatus.Experimental
    protected PartComponent<A, TooltipPart, ItemState<Text>> defaults() {
        return PartComponent.<A, TooltipPart, ItemState<Text>>builder("Tooltip").arrangeable()
                .plain(this::defaultPlain).packed(this::packed).build();
    }

    private Node<A> packed(BuildScope scope, PartComponent<A, TooltipPart, ItemState<Text>> parts) {
        var state = ItemState.builder(hint).build();
        var content = parts.part(TooltipPart.CONTENT, state, true, Style.builder().build(), child);
        var body = parts.arrange(scope, state, true, java.util.Map.of(TooltipPart.CONTENT, content), () -> content);
        return Node.hover(DataLabels.name(scope, name), hint, body);
    }

    @Override @ApiStatus.Experimental
    protected Node<A> defaultPlain(BuildScope scope) {
        return Node.hover(DataLabels.name(scope, name), hint, child);
    }
}
