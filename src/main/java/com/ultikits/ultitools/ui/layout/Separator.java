package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.EnumMap;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;

/** A rule with an optional centered label. Vertical rules take an explicit height in pixels.
 * In a row, wrap a horizontal rule in {@code Node.fill(rule)} to assign its width.
 * Plain output keeps only the optional label.
 * Example: {@code var rule = Separator.<String>horizontal(Text.plain("Today"));}
 * @since 7.15.0 */
@ApiStatus.Experimental
public final class Separator {
    private Separator() {}

    /** @since 7.15.0 */
    @ApiStatus.Experimental public static <A> PartComponent<A,SeparatorPart,ControlState> horizontal() {
        return create(0,null);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public static <A> PartComponent<A,SeparatorPart,ControlState> horizontal(Text label) {
        return create(0,Objects.requireNonNull(label));
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public static <A> PartComponent<A,SeparatorPart,ControlState> vertical(int height) {
        return create(checked(height),null);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public static <A> PartComponent<A,SeparatorPart,ControlState> vertical(int height, Text label) {
        return create(checked(height),Objects.requireNonNull(label));
    }

    private static int checked(int height) {
        if (height < 1) throw new IllegalArgumentException("Separator height must be positive, use horizontal() for a row");
        return height;
    }

    private static <A> PartComponent<A,SeparatorPart,ControlState> create(int height, Text label) {
        return PartComponent.<A,SeparatorPart,ControlState>builder("Separator").arrangeable()
                .plain(scope -> label == null ? Node.space(0,0) : Node.text(label))
                .packed((scope,parts) -> {
                    boolean row = height == 0;
                    if (row && scope.defaultWidth() == 0 && !parts.rearranges()) {
                        throw new IllegalArgumentException("Wrap a horizontal Separator in Node.fill(rule) inside a row");
                    }
                    var state = ControlState.builder(label == null ? Text.plain("") : label).value(height).build();
                    var nodes = new EnumMap<SeparatorPart,Node<A>>(SeparatorPart.class);
                    UiComponent<A> line = local -> rule(local,parts,state,row);
                    nodes.put(SeparatorPart.LINE,line);
                    if (label == null) {
                        parts.unavailable(SeparatorPart.LABEL,"pass a label to the separator factory");
                        return parts.arrange(scope,state,true,nodes,() -> row ? line :
                                Node.box(Style.builder().height(height).build(),line));
                    }
                    var base = Style.builder().textColor(scope.theme().muted());
                    if (row) base.maxWidth(Math.max(1,scope.width()-16));
                    var text = parts.part(SeparatorPart.LABEL,state,true,base.build(),
                            Node.<A>text(label).overflow(Node.Overflow.ELLIPSIS));
                    nodes.put(SeparatorPart.LABEL,text);
                    return parts.arrange(scope,state,true,nodes,() -> row
                            ? Node.row(4,Node.fill(line),text,Node.fill(line)).crossAxis(Node.Alignment.CENTER)
                            : Node.box(Style.builder().height(height).build(),
                                    Node.column(4,Node.fill(line),text,Node.fill(line)).crossAxis(Node.Alignment.CENTER)));
                }).build();
    }

    private static <A> Node<A> rule(BuildScope local, PartComponent<A,SeparatorPart,ControlState> parts,
                                    ControlState state, boolean row) {
        if ((row ? local.width() : local.height()) < 1) {
            throw new IllegalArgumentException("Separator.LINE needs at least one pixel. Increase the rule length");
        }
        var base = Style.builder().fill(local.theme().border())
                .width(row ? local.width() : 1).height(row ? 1 : local.height()).build();
        var style = parts.graphic(local,SeparatorPart.LINE,state,base);
        return parts.resolvedPart(SeparatorPart.LINE,state,true,style,Node.space(0,0));
    }
}
