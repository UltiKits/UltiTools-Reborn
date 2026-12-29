package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;

/** Image components backed by the page owner's {@link DialogImages}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public final class Images {
    private Images() {}

    /** For dialog-images/badge.png use {@code Images.image("badge", 24, 24, Text.plain("Badge"))}.
     * Use the original pixel dimensions and supply meaningful text for the plain dialog.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> UiComponent<A> image(String id, int width, int height, Text alt) {
        Objects.requireNonNull(alt);
        var image = new Node.Image<A>(Objects.requireNonNull(id), width, height);
        return new UiComponent<>() {
            @Override public Node<A> build(BuildScope scope) {
                return Node.box(Style.builder().fill(scope.theme().surface()).border(scope.theme().border()).build(), image);
            }
            @Override public Node<A> buildPlain(BuildScope scope) { return Node.text(alt); }
        };
    }
}
