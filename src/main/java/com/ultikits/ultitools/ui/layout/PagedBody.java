package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.Objects;
import java.util.OptionalInt;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.ApiStatus;

/**
 * One page of resolved body text. Build it inside a component, reserving space for
 * navigation. Use the returned offset as the next page's state. For example:
 * <pre>{@code
 * UiComponent<Integer> reader = scope -> {
 *     var area = scope.withSize(scope.width(), 32);
 *     var page = PagedBody.<Integer>of(area, source, offset);
 *     if (page.nextStart().isEmpty()) return page;
 *     return Node.column(2, page, Controls.button(Text.plain("Next"),
 *             page.nextStart().getAsInt()).key("next-" + offset));
 * };
 * }</pre>
 * Leave at least one pixel before the button below the text (two here)
 * so its top edge does not cover descenders in letters such as g and y.
 * The panel uses label wrapping, color and bold. The plain dialog also retains
 * italics, underline and strikethrough. Unmeasurable text uses the dialog's
 * ordinary plain fallback, which estimates width per grapheme. The supplied
 * height determines the line count even inside a box with a line limit.
 * Click and hover events, custom fonts and obfuscation are discarded on both
 * paths. Resolve translatable components first, or item names can appear as
 * literal keys such as {@code item.minecraft.diamond}.
 * Keep the resolved source stable between pages. Save the visited start
 * offsets to implement a Previous button.
 *
 * @param <A> action type of the surrounding layout
 * @since 7.16.0
 */
@ApiStatus.Experimental
public final class PagedBody<A> implements UiComponent<A> {
    private final Node.Label<A> label;
    private final OptionalInt next;

    private PagedBody(Node.Label<A> label, int next) {
        this.label = label;
        this.next = next < 0 ? OptionalInt.empty() : OptionalInt.of(next);
    }

    /** Uses {@link FontSize#BODY}. Start at zero for the first page.
     * @since 7.16.0 */
    @ApiStatus.Experimental
    public static <A> PagedBody<A> of(BuildScope scope, Text source, int start) {
        return of(scope, source, start, FontSize.BODY);
    }

    /** Fills complete lines within the supplied scope, including explicit blank lines.
     * @throws IllegalArgumentException if the start is not a grapheme boundary in the
     * resolved string, or the area cannot fit a line or a required grapheme
     * @since 7.16.0 */
    @ApiStatus.Experimental
    public static <A> PagedBody<A> of(BuildScope scope, Text source, int start, FontSize size) {
        Objects.requireNonNull(size, "size");
        LayoutChecks.positive(scope.width(), "PagedBody width");
        LayoutChecks.fit("PagedBody", "height", size.pixels(), scope.height());
        var text = StyledText.read(scope.resolve().apply(source), true);
        var chars = BreakIterator.getCharacterInstance(scope.locale());
        chars.setText(text.text());
        if (start < 0 || start > text.text().length() || !chars.isBoundary(start)) {
            throw new IllegalArgumentException("PagedBody start " + start
                    + " is not a grapheme boundary. Use 0 or the previous page's nextStart().");
        }
        var label = Node.<A>text(source).size(size).bold(false);
        var wrapper = new LabelLines(label, scope, "PagedBody", scope.width(), scope.height(), text, null);
        var lines = new ArrayList<LabelLines.Line>();
        int next = wrapper.split(lines, start, scope.height() / size.pixels());
        var body = Component.text();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) body.append(Component.newline());
            var line = lines.get(i);
            body.append(text.component(line.start(), line.end()));
        }
        var page = Text.literal(body.build().compact());
        return new PagedBody<>(Node.<A>text(page).size(size).bold(false), next);
    }

    /** The styled lines of this page, also used by the plain fallback.
     * @since 7.16.0 */
    @ApiStatus.Experimental
    public Text text() { return label.text(); }

    /** UTF-16 offset into the resolved source, empty on the last page.
     * An offset at the end of the string can represent a trailing empty line.
     * @since 7.16.0 */
    @ApiStatus.Experimental
    public OptionalInt nextStart() { return next; }

    /** @since 7.16.0 */
    @ApiStatus.Experimental
    @Override public Node<A> build(BuildScope scope) {
        return Node.box(Style.builder().maxLines(Integer.MAX_VALUE).build(), label);
    }
}
