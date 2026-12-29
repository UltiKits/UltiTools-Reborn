package com.ultikits.ultitools.testkit.ui;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.UiIntent;
import com.ultikits.ultitools.ui.dialog.DialogBackend;
import com.ultikits.ultitools.ui.dialog.LayoutFallback;
import com.ultikits.ultitools.ui.dialog.layout.LayoutFonts;
import com.ultikits.ultitools.ui.layout.*;
import java.util.*;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * Snapshot of a drawing. Lines, names, hints and blocker names are plain text without styling. For example, {@code TestLayout.record(page, scope).clickKey("save")}
 * returns the action for an assertion without running page code. Use TestDialogs for live sessions.
 * @since 7.15.0
 */
@ApiStatus.Experimental
public final class TestLayout<A> {
    /** A region in paint order, including hover-only and completely covered regions.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public record Target(String name, @Nullable String key, @Nullable String hint, boolean clickable,
                         List<String> blockedBy) {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Target { blockedBy = List.copyOf(blockedBy); }
    }

    private final Drawing<A> drawing;
    private final List<DrawCommand.Hit> hits;
    private final List<Target> targets;

    TestLayout(Drawing<A> drawing, BuildScope scope) {
        this.drawing = drawing;
        hits = drawing.commands().stream().filter(DrawCommand.Hit.class::isInstance)
                .map(DrawCommand.Hit.class::cast).toList();
        var result = new ArrayList<Target>();
        int width = hits.stream().mapToInt(h -> h.rect().x() + h.rect().width()).max().orElse(0);
        int height = hits.stream().mapToInt(h -> h.rect().y() + h.rect().height()).max().orElse(0);
        var owner = new String[height][width];
        for (var hit : hits.reversed()) {
            String name = scope.plain(hit.name());
            var blockers = new LinkedHashSet<String>();
            Rect r = hit.rect();
            boolean visible = false;
            for (int y = r.y(); y < r.y() + r.height(); y++) {
                for (int x = r.x(); x < r.x() + r.width(); x++) {
                    if (owner[y][x] == null) {
                        visible = true;
                        owner[y][x] = name;
                    } else { blockers.add(owner[y][x]); }
                }
            }
            result.add(new Target(name, hit.key(), hit.hint() == null ? null : scope.plain(hit.hint()),
                    visible && hit.actionId() != null, visible ? List.of() : List.copyOf(blockers)));
        }
        targets = List.copyOf(result.reversed());
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public Set<Integer> clickableActionIds() {
        Set<Integer> ids = new HashSet<>();
        for (int i = 0; i < targets.size(); i++) {
            if (targets.get(i).clickable()) { ids.add(hits.get(i).actionId()); }
        }
        return Set.copyOf(ids);
    }

    /** Create a viewer for {@link #record} and {@link #plainPages} with the built-in dialog font metrics.
     * Supply a resolver for the same locale, for example {@code text -> messages.render(text, locale)}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static BuildScope scope(Layout<?> layout, Locale locale, Function<Text, Component> resolve) {
        return BuildScope.of(layout.theme(), Layout.contentWidth(), locale, LayoutFonts.INSTANCE, resolve);
    }

    /** Uses the supplied text measure and locale. Form pages also compile the native fields and buttons
     * with default navigation labels. Layout and rendering errors propagate to the test.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> TestLayout<A> record(Layout<A> layout, BuildScope scope) {
        var drawing = Drawing.layout(layout, scope.locale(), scope.measure(), scope.resolve());
        DialogBackend.checkFormLayout(layout, drawing, scope);
        return new TestLayout<>(drawing, scope);
    }

    /** Inspect ordinary dialog intents with styled Text values without changing the session.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static List<UiIntent<?>> plainPages(Layout<?> layout, BuildScope scope) {
        return LayoutFallback.pages(layout, scope);
    }

    /** Text lines in paint order, including the heading when drawn. Native inputs and buttons are separate.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public List<String> lines() { return lines(false); }

    List<String> lines(boolean omitHeading) {
        return drawing.commands().stream().filter(DrawCommand.Line.class::isInstance)
                .map(DrawCommand.Line.class::cast)
                .filter(line -> !omitHeading || line.y() >= FontSize.TITLE.pixels())
                .map(line -> line.runs().stream()
                        .map(DrawCommand.Run::text).collect(java.util.stream.Collectors.joining())).toList();
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public List<Target> targets() { return targets; }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public A clickName(String name) { return drawing.actions().get(actionId(name, false)); }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public A clickKey(String key) { return drawing.actions().get(actionId(key, true)); }

    int actionId(String value, boolean byKey) {
        Objects.requireNonNull(value);
        int found = -1;
        Target unavailable = null;
        for (int i = 0; i < targets.size(); i++) {
            var target = targets.get(i);
            if (!value.equals(byKey ? target.key() : target.name())) { continue; }
            // The popup mask shares the dismiss action's name.
            if (!target.clickable()) {
                unavailable = target;
                continue;
            }
            if (found >= 0) { throw new IllegalArgumentException("Ambiguous layout target: " + value); }
            found = i;
        }
        if (found >= 0) { return hits.get(found).actionId(); }
        if (unavailable != null) {
            throw new IllegalStateException(value + (unavailable.blockedBy().isEmpty()
                    ? " is hover-only" : " is covered by " + unavailable.blockedBy()));
        }
        throw new IllegalArgumentException("Unknown layout target: " + value);
    }
}
