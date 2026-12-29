package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;

/** A non-interactive loading spinner. Defaults to 8 by 8 pixels. Supply a localized label for the plain view.
 * Snaps vertically to a text line (up to 4 px away).
 * The client keeps its current frame across page changes and reopens. Replace when ready.
 * <pre>{@code Node<String> pending = Spinner.of(Text.plain("Loading orders"));}</pre>
 * @since 7.15.0 */
@ApiStatus.Experimental
public final class Spinner<A> extends DataComponent<A, SpinnerPart, Text, Spinner<A>> {
    private final Text label;

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> Spinner<A> of(Text label) {
        return new Spinner<>(label);
    }

    private Spinner(Spinner<A> source, Edits<A, SpinnerPart, Text> edits) {
        super(edits);
        label = source.label;
    }

    @Override protected Spinner<A> copy(Edits<A, SpinnerPart, Text> edits) {
        return new Spinner<>(this, edits);
    }

    private Spinner(Text label) {
        Objects.requireNonNull(label, "label");
        this.label = label;
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public Text label() { return label; }

    /** @since 7.15.0 */
    @Override @ApiStatus.Experimental
    protected PartComponent<A, SpinnerPart, ItemState<Text>> defaults() {
        return PartComponent.<A, SpinnerPart, ItemState<Text>>builder("Spinner").arrangeable().plain(this::defaultPlain)
                .packed((scope, parts) -> {
                    var state = ItemState.builder(label).build();
                    var style = parts.graphic(scope, SpinnerPart.INDICATOR, state, Style.builder()
                            .width(8).height(8).textColor(scope.theme().accent()).build());
                    UiComponent<A> animation = local -> {
                        int size = style.height() == 0 ? 8 : style.height() - style.paddingTop() - style.paddingBottom();
                        if (size < 8 || size != local.width())
                            throw new IllegalArgumentException("SpinnerPart.INDICATOR requires square content in [8, 162]");
                        return Shape.spinner().size(size)
                                .fill(Objects.requireNonNullElse(style.textColor(), scope.theme().accent())).build();
                    };
                    var node = parts.resolvedPart(SpinnerPart.INDICATOR, state, true, style, animation);
                    return parts.arrange(scope, state, true, java.util.Map.of(SpinnerPart.INDICATOR, node), () -> node);
                }).build();
    }

    @Override
    protected Node<A> defaultPlain(BuildScope scope) {
        return Node.text(DataLabels.name(scope, label));
    }
}
