package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;

/** A non-selectable surface. Omit any slot, including all four.
 * <pre>{@code
 * var view = Card.<String>builder().title(Text.plain("Inventory")).build();
 * }</pre>
 * @since 7.15.0 */
@ApiStatus.Experimental
public final class Card {
    private Card() {}

    /** @since 7.15.0 */
    @ApiStatus.Experimental public static <A> Builder<A> builder() {
        return new Builder<>();
    }

    /** Configure the slots before building an immutable view.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Builder<A> {
        private Text title;
        private Text description;
        private Node<A> content;
        private Node<A> footer;

        private boolean compact;

        private Builder() {}

        /** Halves packed padding and slot spacing. Plain dialogs keep the same lines.
         * @since 7.16.0 */
        @ApiStatus.Experimental public Builder<A> compact() {
            compact = true;
            return this;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> title(Text value) {
            title = Objects.requireNonNull(value);
            return this;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> description(Text value) {
            description = Objects.requireNonNull(value);
            return this;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> content(Node<A> value) {
            content = Objects.requireNonNull(value);
            return this;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> footer(Node<A> value) {
            footer = Objects.requireNonNull(value);
            return this;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public PartComponent<A,CardPart,ControlState> build() {
            return new View<>(title, description, content, footer, compact).create();
        }
    }

    private record View<A>(Text title, Text description, Node<A> content, Node<A> footer, boolean compact) {
        PartComponent<A,CardPart,ControlState> create() {
            var builder = PartComponent.<A,CardPart,ControlState>builder("Card").arrangeable();
            return builder.packed(this::packed).plain(this::plain).build();
        }

        Node<A> packed(BuildScope scope, PartComponent<A,CardPart,ControlState> parts) {
            var theme = scope.theme();
            var state = ControlState.builder(title == null ? Text.plain("") : title).build();
            var frame = new DisplayFrame<>(scope,parts,CardPart.BODY,state);
            frame.headings(CardPart.TITLE,CardPart.DESCRIPTION,title,description);
            frame.add(CardPart.CONTENT,Style.builder(),content);
            frame.add(CardPart.FOOTER,Style.builder(),footer);
            return frame.finish(Style.builder().width(scope.defaultWidth()).padding(compact ? 3 : 6).radius(4)
                    .fill(theme.surface()).border(theme.border()),Node.Alignment.START, compact ? 2 : 4);
        }

        Node<A> plain(BuildScope scope, PartComponent<A,CardPart,ControlState> parts) {
            var lines = new java.util.ArrayList<Node<A>>();
            if (title != null) lines.add(Node.text(title));
            if (description != null) lines.add(Node.text(description));
            if (content != null) lines.add(content);
            if (footer != null) lines.add(footer);
            return Node.column(0,lines);
        }
    }
}
