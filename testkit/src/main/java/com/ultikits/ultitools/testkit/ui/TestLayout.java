package com.ultikits.ultitools.testkit.ui;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.UiIntent;
import com.ultikits.ultitools.ui.dialog.DialogBackend;
import com.ultikits.ultitools.ui.dialog.LayoutFallback;
import com.ultikits.ultitools.ui.dialog.layout.LayoutFonts;
import com.ultikits.ultitools.ui.dialog.panel.PanelTheme;
import com.ultikits.ultitools.ui.layout.*;
import net.kyori.adventure.text.format.TextColor;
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
    private final TextMeasure measure;
    private final int background;
    private final List<DrawCommand.Hit> hits;
    private final List<Target> targets;

    TestLayout(Drawing<A> drawing, BuildScope scope) {
        this(drawing, scope, scope.theme().background());
    }

    TestLayout(Drawing<A> drawing, BuildScope scope, int background) {
        this.drawing = drawing;
        this.measure = scope.measure();
        this.background = background;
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
        return new TestLayout<>(drawing, scope, TestLayout.background(layout));
    }

    /** Inspect ordinary dialog intents with styled Text values without changing the session.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static List<UiIntent<?>> plainPages(Layout<?> layout, BuildScope scope) {
        return LayoutFallback.pages(layout, scope);
    }

    static int background(Layout<?> layout) {
        return !layout.contentFill() && layout.backgroundImage() != null ? -1 : layout.controlTheme().background();
    }

    private record Layer(Rect rect, DrawCommand paint) {}

    /** Reports every nonblank text run below 3:1 contrast, including colors supplied in
     * the text itself. Samples the horizontal centerline against preceding fills,
     * gradients and solid circles, using the theme background for uncovered areas.
     * Samples obscured by images or unsupported graphics are skipped. A skipped
     * sample provides no evidence of sufficient contrast. This drawing check
     * excludes borders, rounded corners, native widgets and client effects.
     * @throws AssertionError listing the text and foreground and background RGB values
     * @since 7.16.0 */
    @ApiStatus.Experimental
    public void assertTextContrast() {
        var fills = new ArrayList<Layer>();
        var failures = new ArrayList<String>();
        for (var command : drawing.commands()) {
            switch (command) {
                case DrawCommand.Box b when b.fill() != null -> fills.add(new Layer(b.rect(), b));
                case DrawCommand.Sprite sprite -> fills.add(new Layer(sprite.rect(), sprite));
                case DrawCommand.Curve curve -> fills.add(new Layer(curve.rect(), curve));
                case DrawCommand.Image image -> fills.add(new Layer(image.rect(), image));
                case DrawCommand.Icon i -> fills.add(new Layer(new Rect(i.x(), i.y(), i.size(), i.size()), i));
                case DrawCommand.Line line -> checkLine(line, fills.reversed(), failures);
                default -> { }
            }
        }
        if (!failures.isEmpty()) throw new AssertionError("Text below 3:1 contrast\n" + String.join("\n", failures));
    }

    private void checkLine(DrawCommand.Line line, List<Layer> fills, List<String> failures) {
        int y = line.y() + line.size().pixels() / 2;
        int left = line.x();
        for (int i = 0; i < line.runs().size(); i++) {
            var run = line.runs().get(i);
            int right = line.x() + measure.width(line.runs().subList(0, i + 1), line.size());
            if (!run.text().isBlank()) checkRun(run, fills, failures, left, right, y);
            left = right;
        }
    }

    private void checkRun(DrawCommand.Run run, List<Layer> fills, List<String> failures,
                          int left, int right, int y) {
        for (int x = left; x < right; x++) {
            int fill = backgroundAt(fills, x, y);
            if (fill >= 0 && PanelTheme.contrast(run.color(), fill) < 3) {
                failures.add("%s (#%06X on #%06X at %d,%d)".formatted(run.text(), run.color(), fill, x, y));
                return;
            }
        }
    }

    private int backgroundAt(List<Layer> fills, int x, int y) {
        for (var layer : fills) {
            var r = layer.rect();
            if (x < r.x() || x >= r.x() + r.width() || y < r.y() || y >= r.y() + r.height()) continue;
            Integer color = sample(layer.paint(), r, x - r.x(), y - r.y());
            if (color != null) return color;
        }
        return background;
    }

    // A transparent pixel exposes the next layer (null). An unknown pixel masks it (-1).
    private static @Nullable Integer sample(DrawCommand paint, Rect r, int x, int y) {
        if (paint instanceof DrawCommand.Box box) {
            int last = (box.horizontalGradient() ? r.width() : r.height()) - 1;
            if (box.gradientEnd() == null || last == 0) return box.fill();
            int offset = box.horizontalGradient() ? x : y;
            return TextColor.lerp((float) offset / last, TextColor.color(box.fill()), TextColor.color(box.gradientEnd())).value();
        }
        double dx = x + 0.5 - r.width() / 2.0;
        double dy = y + 0.5 - r.height() / 2.0;
        return graphicColor(paint, r, dx, dy);
    }

    private static @Nullable Integer graphicColor(DrawCommand paint, Rect r, double dx, double dy) {
        double radius = Math.hypot(dx, dy);
        if (paint instanceof DrawCommand.Curve c && c.points().isEmpty() && c.sweep() == 360
                && c.hole() == 0 && c.style().fill() != null && c.style().border() == null) {
            return radius < r.width() / 2.0 ? c.style().fill() : null;
        }
        if (paint instanceof DrawCommand.Sprite sprite && sprite.id().startsWith("chart/pie/")) {
            return sliceColor(sprite, radius, dx, dy);
        }
        return -1;
    }

    // Shape.arc emits one- or eight-degree slices clockwise from north.
    private static @Nullable Integer sliceColor(DrawCommand.Sprite sprite, double radius, double dx, double dy) {
        var parts = sprite.id().split("/");
        double angle = (Math.toDegrees(Math.atan2(dx, -dy)) + 360) % 360 - Integer.parseInt(parts[2]);
        if (radius >= 32 || angle < 0 || angle >= (parts.length == 4 ? 8 : 1)) return null;
        return sprite.tint();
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
