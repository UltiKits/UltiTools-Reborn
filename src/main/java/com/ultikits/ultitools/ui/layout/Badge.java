package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Tone;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;

/** A compact, single-line status. Keep essential information in the label.
 * Example: {@code var badge = Badge.<String>of(Text.plain("Ready"), Tone.SUCCESS);}
 * @since 7.15.0 */
@ApiStatus.Experimental
public final class Badge {
    private Badge() {}

    /** @since 7.15.0 */
    @ApiStatus.Experimental public static <A> PartComponent<A,BadgePart,ControlState> of(Text label) {
        return of(label,Tone.DEFAULT);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public static <A> PartComponent<A,BadgePart,ControlState> of(Text label, Tone tone) {
        Objects.requireNonNull(label);
        Objects.requireNonNull(tone);
        return PartComponent.<A,BadgePart,ControlState>builder("Badge").arrangeable()
                .plain(scope -> Node.text(DataLabels.singleName(scope,label))).packed((scope,parts) -> {
                    var name = DataLabels.singleName(scope,label);
                    var state = ControlState.builder(name).tone(tone).build();
                    var frame = new DisplayFrame<>(scope,parts,BadgePart.BODY,state);
                    frame.add(BadgePart.LABEL,Style.builder(),Node.<A>text(name).overflow(Node.Overflow.ELLIPSIS));
                    var theme = scope.theme();
                    return frame.finish(Style.builder().padding(3).paddingLeft(6).paddingRight(6).radius(6)
                            .fill(theme.surface()).border(DisplayFrame.color(theme,tone)),Node.Alignment.CENTER);
                }).build();
    }
}
