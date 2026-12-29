package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import org.jetbrains.annotations.Nullable;

import static com.ultikits.ultitools.ui.layout.LayoutChecks.fit;

/** Measure once per occurrence, then record in paint order after parent offsets are known. */
final class LayoutEngine<A> {
    private static final int GAP = 4;
    private final BuildScope scope;
    private final int width;
    private final int height;
    private final List<DrawCommand> commands = new ArrayList<>();
    private final List<A> actions = new ArrayList<>();
    private FontSize fontSize = FontSize.BODY;
    private Integer textColor;
    private boolean bold;
    private Node.Alignment textAlign;
    private Integer maxLines;
    private static final Style EMPTY = Style.builder().build();
    private final java.util.Set<PartComponent<A, ?, ?>> disabled =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    private PartComponent.Replacement<A> replacement;
    private boolean nativeControl;
    private boolean overlay;
    private boolean pageLayout;
    private @Nullable Runnable popup;
    private final List<DrawCommand.Hit> automaticHints = new ArrayList<>();
    private @Nullable List<Component> targetHints;
    private int used;
    private int depth;

    LayoutEngine(BuildScope scope, int height) {
        this.scope = scope;
        this.width = scope.width();
        this.height = height;
        LayoutChecks.size(height, "height");
    }

    private interface Paint { void at(int x, int y); }
    // Resolve the final slot after measuring siblings, without rebuilding components.
    private interface Resize { Tile to(int width, int height); }

    // Layout reserves the margins. Targets use the box inside them, even through a component.
    private record Tile(int w, int h, @Nullable Rect box, boolean aligned, @Nullable Resize resize, Paint paint) {
        Tile(int w, int h, Paint paint) { this(w, h, null, false, null, paint); }

        Tile expand(int width, int height) {
            return resize == null || (w == width && h == height) ? this : resize.to(width, height);
        }

        Rect bounds(int x, int y) {
            return box == null ? new Rect(x, y, w, h)
                    : new Rect(x + box.x(), y + box.y(), box.width(), box.height());
        }

        Paint offset(int dx, int dy) { return (x, y) -> paint.at(x + dx, y + dy); }
    }

    Drawing<A> page(Layout<A> page) {
        pageLayout = true;
        int top = 0;
        if (!page.noTitle()) {
            Style style = page.parts().style(scope.theme(),LayoutPart.TITLE,page.title());
            var title = Node.<A>text(page.title()).size(style.fontSize()==null ? FontSize.TITLE : style.fontSize())
                    .color(style.textColor()).bold(style.bold()==null || style.bold()).overflow(Node.Overflow.ELLIPSIS);
            Tile heading = measure(page.parts().node(scope.withSize(width,10),LayoutPart.TITLE,page.title(),style,title),
                    width,10,"title");
            heading.paint.at(0, 0);
            top = fit("title", "height", 10 + GAP, height);
        }
        Tile footer = page.footer() == null ? null : measure(page.footer(), width, height - top, "footer");
        int reserved = footer == null ? 0 : fit("footer", "height", footer.h + GAP, height - top);
        Tile body = measure(page.root(), width, height - top - reserved, "root");
        body.paint.at(0, top);
        if (footer != null) { footer.paint.at(0, top + body.h + GAP); }
        return finish(top + body.h + reserved);
    }

    Drawing<A> record(Node<A> node) {
        Tile tile = measure(node, width, height, "root", height);
        tile.paint.at(0, 0);
        return finish(tile.h);
    }

    private Drawing<A> finish(int actualHeight) {
        used = actualHeight;
        flushHints(0);
        if (popup != null) { popup.run(); }
        return new Drawing<>(commands, actions, used);
    }

    // Hit testing runs backwards. An automatic hint loses to every explicit target in its layer.
    private void flushHints(int layerStart) {
        commands.addAll(layerStart, automaticHints);
        automaticHints.clear();
    }

    private Tile measureReplacement(PartComponent.Replacement<A> change, Node<A> node,
                                    int w, int h, String path, int minHeight, boolean naturalWidth) {
        var previous = replacement;
        replacement = change;
        try {
            return measure(node, w, h, path, minHeight, naturalWidth);
        } finally {
            replacement = previous;
        }
    }

    private Tile measure(Node<A> node, int w, int h, String parent) {
        return measure(node, w, h, parent, 0);
    }

    private Tile measure(Node<A> node, int w, int h, String parent, int minHeight) {
        return measure(node, w, h, parent, minHeight, false);
    }

    private Tile measure(Node<A> node, int w, int h, String parent, int minHeight, boolean naturalWidth) {
        if (node == null) { throw new IllegalArgumentException(parent + " returned null from build"); }
        if (replacement != null && node == replacement.original()) {
            return measureReplacement(null, node, w, h, parent, minHeight, naturalWidth);
        }
        String path = parent + "/" + name(node);
        if (++depth > 64) { throw new IllegalArgumentException(path + " exceeds nesting depth 64 (recursive component?)"); }
        Tile tile = switch (node) {
            case PartComponent.Replacement<A> change ->
                    measureReplacement(change, change.result(), w, h, path, minHeight, naturalWidth);
            case PartComponent.Slot<A> slot -> {
                // A side slot can lift its own card's restriction, never an enclosing control's.
                var owner = slot.owner();
                boolean changed = slot.enabled() ? disabled.remove(owner) : disabled.add(owner);
                try {
                    var local = scope.withSize(w, h);
                    yield measure(slot.build(local), w, h, path, minHeight, naturalWidth);
                } finally {
                    if (changed && slot.enabled()) disabled.add(owner);
                    if (changed && !slot.enabled()) disabled.remove(owner);
                }
            }
            case Shape<A> s when s.curve != null && scope.measure() instanceof TextMeasure.Curves -> {
                var c = s.curve;
                yield leaf(c.rect().width(), c.rect().height(), r -> new DrawCommand.Curve(
                        r,c.style(),c.hole(),c.start(),c.sweep(),c.thickness(),c.points()));
            }
            case UiComponent<A> component -> {
                var local = scope.withSize(w, h);
                yield measure(component.build(local), w, h, path, minHeight, naturalWidth);
            }
            case Node.Grid<A> grid -> grid(grid, w, h, path);
            case Node.Flow<A> flow -> linear(flow, w, h, path);
            case Node.Fill<A> _, Node.Flexible<A> _ -> throw new IllegalArgumentException(path + " requires a bounded row or column");
            case Node.Space<A> space -> new Tile(space.width(), space.height(), (x, y) -> {});
            case Node.Align<A> align -> {
                Tile child = measure(align.child(), w, h, path);
                yield aligned(align, child, w, Math.max(minHeight, child.h));
            }
            case Node.Box<A> box -> box(box, w, h, path, naturalWidth);
            case Node.Label<A> label -> label(label, w, h, path, naturalWidth);
            case Node.Icon<A> icon -> new Tile(icon.size(), icon.size(),
                    (x, y) -> commands.add(new DrawCommand.Icon(icon.icon(), x, y, icon.size())));
            case Node.Target<A> target -> {
                Tile child = measure(target.child(), w, h, path, minHeight, naturalWidth);
                boolean passive = !disabled.isEmpty();
                if (!passive && target.action() != null && replacement != null) replacement.warn();
                yield passive && target.hint() == null ? child : target(target, child, passive);
            }
            case Node.Stack<A> stack -> stack(stack, w, h, path);
            case Node.Sprite<A> sprite -> leaf(sprite.width(), sprite.height(),
                    r -> new DrawCommand.Sprite(sprite.id(), r, sprite.tint()));
            case Node.Image<A> image -> leaf(image.width(), image.height(),
                    r -> new DrawCommand.Image(image.reference(), r));
            case Node.NativeControl<A> control -> {
                nativeControl = true;
                yield leaf(control.width(), control.height(), r -> new DrawCommand.NativeControl(control.input(), r));
            }
            case Node.Overlay<A> layer -> overlay(layer, w, h, path);
        };
        if (nativeControl && overlay) { throw new IllegalArgumentException(path + " cannot mix Overlay and NativeControl"); }
        fit(path, "width", tile.w, w);
        fit(path, "height", tile.h, h);
        depth--;
        return tile;
    }

    private static Tile aligned(Node.Align<?> align, Tile child, int width, int height) {
        Tile content = child.expand(align.horizontal() == Node.Alignment.STRETCH ? width : child.w,
                align.vertical() == Node.Alignment.STRETCH ? height : child.h);
        return new Tile(width, height, null, true, (w, h) -> aligned(align, child, w, h),
                content.offset(offset(align.horizontal(), width - content.w),
                        offset(align.vertical(), height - content.h)));
    }

    private Tile target(Node.Target<A> target, Tile child, boolean passive) {
        Resize resize = child.resize == null ? null : (w, h) -> target(target, child.expand(w, h), passive);
        return new Tile(child.w, child.h, child.box, child.aligned, resize, (x, y) -> {
            var outer = targetHints;
            targetHints = new ArrayList<>();
            int index = commands.size();
            Integer id = passive ? null : register(target.action());
            child.paint.at(x, y);
            Text hint = target.hint();
            if (!targetHints.isEmpty()) {
                if (hint != null) {
                    var authored = StyledText.read(scope.resolve().apply(hint));
                    targetHints.add(authored.component(0, authored.text().length()));
                }
                hint = Text.literal(Component.join(JoinConfiguration.newlines(), targetHints).compact());
            }
            targetHints = outer;
            commands.add(index, new DrawCommand.Hit(child.bounds(x, y),
                    id, target.name(), hint, passive ? null : target.key()));
        });
    }

    private static String name(Node<?> node) {
        Node<?> inner = node;
        while (inner instanceof Node.Target<?> target) inner = target.child();
        if (inner instanceof PartComponent<?, ?, ?> component) return component.name();
        if (inner instanceof PartComponent.Slot<?> slot) return slot.path();
        if (node instanceof Node.Flow<?> flow) { return flow.direction().name().toLowerCase(Locale.ROOT); }
        String simple = node.getClass().getSimpleName();
        return simple.isEmpty() ? node.getClass().getName() : simple;
    }

    private Tile leaf(int w, int h, Function<Rect, DrawCommand> draw) {
        return new Tile(w, h, (x, y) -> commands.add(draw.apply(new Rect(x, y, w, h))));
    }

    private @Nullable Integer register(@Nullable A action) {
        if (action == null) { return null; }
        actions.add(action);
        return actions.size() - 1;
    }

    private Tile overlay(Node.Overlay<A> layer, int w, int h, String path) {
        if (!disabled.isEmpty()) return measure(layer.anchor(), w, h, path + ".anchor");
        if (overlay) { throw new IllegalArgumentException(path + " allows only one Overlay per drawing"); }
        overlay = true;
        Tile anchor = measure(layer.anchor(), w, h, path + ".anchor");
        Tile menu = measure(layer.popup(), width, height, path + ".popup");
        return new Tile(anchor.w, anchor.h, (x, y) -> {
            anchor.paint.at(x, y);
            int right = width - x;
            int below = height - y - anchor.h;
            fit(path + ".popup", "width", menu.w, Math.max(right, x + anchor.w));
            fit(path + ".popup", "height", menu.h, Math.max(below, y));
            int left = menu.w <= right ? x : x + anchor.w - menu.w;
            int top = menu.h <= below ? y + anchor.h : y - menu.h;
            popup = () -> {
                used = Math.max(used, top + menu.h);
                commands.add(new DrawCommand.Hit(new Rect(0, 0, width, pageLayout ? used : height),
                        register(layer.dismissAction()), layer.dismissName(), null, null));
                commands.add(new DrawCommand.Hit(new Rect(left, top, menu.w, menu.h), null, layer.dismissName(), null, null));
                int start = commands.size();
                menu.paint.at(left, top);
                flushHints(start);
            };
        });
    }

    private Tile stack(Node.Stack<A> stack, int w, int h, String path) {
        int sw = fit(path, "width", stack.width(), w);
        int sh = fit(path, "height", stack.height(), h);
        List<Paint> layers = new ArrayList<>();
        for (var at : stack.layers()) {
            String child = path + "[" + layers.size() + "]";
            fit(child, "x", at.x(), sw);
            fit(child, "y", at.y(), sh);
            int availableHeight = sh - at.y();
            layers.add(measure(at.child(), sw - at.x(), availableHeight, child, availableHeight)
                    .offset(at.x(), at.y()));
        }
        return group(sw, sh, layers);
    }

    private Tile box(Node.Box<A> box, int w, int h, String path, boolean naturalWidth) {
        Style s = box.style();
        int mx = fit(path, "marginLeft + marginRight", (long) s.marginLeft() + s.marginRight(), w);
        int my = fit(path, "marginTop + marginBottom", (long) s.marginTop() + s.marginBottom(), h);
        int outerW = limit(path, "width", s.width(), s.minWidth(), s.maxWidth(), w - mx);
        int outerH = limit(path, "height", s.height(), s.minHeight(), s.maxHeight(), h - my);
        int px = fit(path, "paddingLeft + paddingRight", (long) s.paddingLeft() + s.paddingRight(), outerW);
        int py = fit(path, "paddingTop + paddingBottom", (long) s.paddingTop() + s.paddingBottom(), outerH);
        boolean wrap = naturalWidth && s.width() == 0;
        Tile child = measureBoxContent(box, path, outerW - px, outerH - py, py, wrap);
        if (hasTextStyle(s) && s.toBuilder().textColor(null).fontSize(null).bold(null)
                .textAlign(null).maxLines(null).build().equals(EMPTY)) return child;
        int bw = s.width() == 0 ? Math.max(s.minWidth(), child.w + px) : outerW;
        int bh = s.height() == 0 ? Math.max(s.minHeight(), child.h + py) : outerH;
        return sizedBox(s, child, bw, bh, outerW, outerH);
    }

    private static boolean hasTextStyle(Style s) {
        return s.textColor() != null || s.fontSize() != null || s.bold() != null
                || s.textAlign() != null || s.maxLines() != null;
    }

    private Tile sizedBox(Style s, Tile child, int bw, int bh, int maxWidth, int maxHeight) {
        int mx = s.marginLeft() + s.marginRight();
        int my = s.marginTop() + s.marginBottom();
        Resize resize = (w, h) -> sizedBox(s, child,
                s.width() == 0 ? Math.min(maxWidth, w - mx) : bw,
                s.height() == 0 ? Math.min(maxHeight, h - my) : bh, maxWidth, maxHeight);
        var bounds = new Rect(s.marginLeft(), s.marginTop(), bw, bh);
        return new Tile(bw + mx, bh + my, bounds, false, resize, (x, y) -> {
            var rect = new Rect(x + s.marginLeft(), y + s.marginTop(), bw, bh);
            if (s.fill() != null || s.border() != null || s.shadow() || !hasTextStyle(s)) {
                commands.add(new DrawCommand.Box(rect, s));
            }
            Tile content = child.aligned ? child.expand(child.w, bh - s.paddingTop() - s.paddingBottom()) : child;
            content.paint.at(rect.x() + s.paddingLeft(), rect.y() + s.paddingTop());
        });
    }

    private Tile measureBoxContent(Node.Box<A> box, String path, int w, int h, int py, boolean naturalWidth) {
        Style s = box.style();
        Node.Alignment priorAlign = textAlign;
        Integer priorLines = maxLines;
        if (s.textAlign() != null) textAlign = s.textAlign();
        if (s.maxLines() != null) maxLines = s.maxLines();
        FontSize priorSize = fontSize;
        Integer priorColor = textColor;
        boolean priorBold = bold;
        if (s.fontSize() != null) fontSize = s.fontSize();
        if (s.textColor() != null) textColor = s.textColor();
        if (s.bold() != null) bold = s.bold();
        int minContentHeight = Math.max(0, Math.max(s.height(), s.minHeight()) - py);
        Tile child = measure(box.child(), w, h, path, minContentHeight, naturalWidth);
        textAlign = priorAlign;
        maxLines = priorLines;
        fontSize = priorSize;
        textColor = priorColor;
        bold = priorBold;
        return child;
    }

    private static int limit(String path, String axis, int fixed, int min, int max, int available) {
        fit(path, axis.equals("width") ? "minWidth" : "minHeight", min, available);
        if (fixed != 0) return fit(path, axis, fixed, available);
        return max == 0 ? available : Math.min(available, max);
    }

    private static int offset(Node.Alignment align, int slack) {
        return switch (align) {
            case START, STRETCH -> 0;
            case CENTER -> slack / 2;
            case END -> slack;
        };
    }

    private static Tile group(int w, int h, List<Paint> paints) {
        return new Tile(w, h, (x, y) -> paints.forEach(p -> p.at(x, y)));
    }

    private static int weight(Node<?> node) {
        return switch (node) {
            case Node.Fill<?> fill -> fill.weight();
            case Node.Flexible<?> flexible -> flexible.weight();
            default -> 0;
        };
    }

    private Tile linear(Node.Flow<A> flow, int w, int h, String path) {
        boolean row = flow.direction() == Node.Direction.ROW;
        int limit = row ? w : h;
        String axis = row ? "width" : "height";
        List<Node<A>> nodes = flow.children();
        int count = nodes.size();
        Tile[] parts = new Tile[count];
        int main = fit(path, axis, (long) flow.gap() * Math.max(0, count - 1), limit);
        long weights = 0;
        for (int i = 0; i < count; i++) {
            int weight = weight(nodes.get(i));
            if (weight > 0) {
                weights += weight;
            } else {
                String child = path + "[" + i + "]";
                parts[i] = measure(nodes.get(i), w, h, child, 0, row);
                main = fit(child + "/" + name(nodes.get(i)), axis, (long) main + (row ? parts[i].w : parts[i].h), limit);
            }
        }
        if (weights != 0) {
            main += distribute(nodes, parts, row, limit - main, weights, w, h, path);
        }
        return arrangeLinear(flow, parts, row, main);
    }

    private Tile arrangeLinear(Node.Flow<A> flow, Tile[] parts, boolean row, int main) {
        int cross = 0;
        for (Tile part : parts) { cross = Math.max(cross, row ? part.h : part.w); }
        int start = 0;
        List<Paint> paints = new ArrayList<>();
        for (Tile measured : parts) {
            boolean stretch = flow.crossAxis() == Node.Alignment.STRETCH;
            Tile part = measured.expand(!row && stretch ? cross : measured.w,
                    row && (stretch || measured.aligned) ? cross : measured.h);
            int shift = offset(flow.crossAxis(), cross - (row ? part.h : part.w));
            paints.add(row ? part.offset(start, shift) : part.offset(shift, start));
            start += (row ? part.w : part.h) + flow.gap();
        }
        return group(row ? main : cross, row ? cross : main, paints);
    }

    private Tile measureFill(Node.Fill<A> fill, boolean row, int share, int w, int h, String path) {
        Tile child = measure(fill.child(), row ? share : w, row ? h : share, path, row ? 0 : share);
        return filled(child, row ? share : child.w, row ? child.h : share);
    }

    private static Tile filled(Tile child, int w, int h) {
        Tile expanded = child.expand(w, h);
        return new Tile(w, h, null, child.aligned, (width, height) -> filled(child, width, height), expanded.paint);
    }

    private int distribute(List<Node<A>> nodes, Tile[] parts, boolean row, int remaining, long weights,
                           int w, int h, String path) {
        int count = nodes.size();
        int used = 0;
        int[] shares = new int[count];
        int extra = remaining;
        for (int i = 0; i < count; i++) {
            int weight = weight(nodes.get(i));
            if (weight > 0) {
                shares[i] = (int) ((long) remaining * weight / weights);
                extra -= shares[i];
            }
        }
        for (int i = 0; i < count; i++) {
            if (parts[i] != null) continue;
            int share = shares[i] + (extra-- > 0 ? 1 : 0);
            if (nodes.get(i) instanceof Node.Fill<A> fill) {
                parts[i] = measureFill(fill, row, share, w, h, path + "[" + i + "]/Fill");
            } else if (nodes.get(i) instanceof Node.Flexible<A> flexible) {
                parts[i] = measure(flexible.child(), row ? share : w, row ? h : share,
                        path + "[" + i + "]/Flexible");
            }
            used += row ? parts[i].w : parts[i].h;
        }
        return used;
    }

    private Tile grid(Node.Grid<A> grid, int w, int h, String path) {
        int columns = grid.columns();
        int room = w - fit(path, "width", (columns - 1L) * grid.gap(), w);
        List<Paint> paints = new ArrayList<>();
        int y = 0;
        for (int start = 0; start < grid.children().size();) {
            if (start > 0) { y = fit(path, "height", (long) y + grid.gap(), h); }
            int rowHeight = 0;
            int count = Math.min(columns, grid.children().size() - start);
            Tile[] cells = new Tile[count];
            for (int i = 0; i < count; i++) {
                int cell = room / columns + (i < room % columns ? 1 : 0);
                cells[i] = measure(grid.children().get(start), cell, h - y, path + "[" + start + "]");
                rowHeight = Math.max(rowHeight, cells[i].h);
                start++;
            }
            int x = 0;
            for (int i = 0; i < count; i++) {
                int cell = room / columns + (i < room % columns ? 1 : 0);
                Tile child = cells[i].expand(grid.crossAxis() == Node.Alignment.STRETCH ? cell : cells[i].w,
                        cells[i].aligned ? rowHeight : cells[i].h);
                paints.add(child.offset(x + offset(grid.crossAxis(), cell - child.w), y));
                x += cell + grid.gap();
            }
            y += rowHeight;
        }
        return group(w, y, paints);
    }

    private Tile label(Node.Label<A> source, int w, int h, String path, boolean naturalWidth) {
        var label = source.size(source.size() == null ? fontSize : source.size())
                .color(source.color() == null ? textColor : source.color())
                .bold(source.bold() == null ? bold : source.bold());
        var text = StyledText.read(scope.resolve().apply(label.text()));
        var lines = new LabelLines(label, scope, path, w, h, text, maxLines).split();
        int step = label.size().pixels();
        var alignment = textAlign == null ? Node.Alignment.START : textAlign;
        int span = textAlign == null || naturalWidth
                ? lines.stream().mapToInt(LabelLines.Line::width).max().orElse(0) : w;
        return new Tile(span, lines.size() * step, (x, y) -> {
            for (int i = 0; i < lines.size(); i++) {
                var line = lines.get(i);
                int left = x + offset(alignment, span - line.width());
                int top = y + i * step;
                commands.add(new DrawCommand.Line(line.runs(), left, top, label.size()));
                if (line.original() == null) { continue; }
                if (targetHints != null) {
                    targetHints.add(line.original());
                } else {
                    Text hint = Text.literal(line.original());
                    var rect = new Rect(left, top, line.width(), step);
                    automaticHints.add(new DrawCommand.Hit(rect, null, hint, hint, null));
                }
            }
        });
    }
}
