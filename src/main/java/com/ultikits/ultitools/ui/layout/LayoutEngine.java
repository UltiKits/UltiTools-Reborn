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
    private boolean intrinsic;
    private boolean fallback;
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
    private record Tile(int w, int h, @Nullable Rect box, boolean aligned, boolean alignLines,
                        @Nullable Resize resize, Paint paint) {
        Tile(int w, int h, Paint paint) { this(w, h, null, false, false, null, paint); }

        Tile expand(int width, int height) {
            return resize == null || (w == width && h == height) ? this : resize.to(width, height);
        }

        // Only text and transparent wrappers can use extra width without an explicit stretch.
        Tile inSlot(int width, int height, boolean stretchWidth, boolean stretchHeight) {
            return expand(stretchWidth || alignLines ? width : w, stretchHeight || aligned ? height : h);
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
        fallback = page.fallback() != null;
        if (!page.noTitle()) {
            Style style = page.parts().style(scope.theme(),LayoutPart.TITLE,page.partState());
            var title = Node.<A>text(page.title()).size(style.fontSize()==null ? FontSize.TITLE : style.fontSize())
                    .color(style.textColor()).bold(style.bold()==null || style.bold()).overflow(Node.Overflow.ELLIPSIS);
            Tile heading = measure(page.parts().node(scope.withSize(width,10),LayoutPart.TITLE,page.partState(),style,title),
                    width,10,"title");
            heading.inSlot(width,10,false,false).paint.at(0, 0);
            top = fit("title", "height", 10 + GAP, height);
        }
        Tile footer = page.footer() == null ? null : measure(page.footer(), width, height - top, "footer");
        int reserved = footer == null ? 0 : fit("footer", "height", footer.h + GAP, height - top);
        Tile body = measure(page.root(), width, height - top - reserved, "root");
        body.inSlot(width, body.h, false, false).paint.at(0, top);
        if (footer != null) { footer.inSlot(width, footer.h, false, false).paint.at(0, top + body.h + GAP); }
        return finish(top + body.h + reserved);
    }

    Drawing<A> record(Node<A> node) {
        Tile tile = measure(node, width, height, "root", height);
        tile.inSlot(width, tile.h, false, false).paint.at(0, 0);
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
                                    int w, int h, String path, int minHeight) {
        var previous = replacement;
        replacement = change;
        try {
            return measure(node, w, h, path, minHeight);
        } finally {
            replacement = previous;
        }
    }

    // Keep the width policy through transparent wrappers. A fixed slot starts a new context.
    private Tile measureIn(Node<A> node, int w, int h, String parent, int minHeight, boolean useContentWidth) {
        boolean previous = intrinsic;
        intrinsic = useContentWidth;
        try {
            return measure(node, w, h, parent, minHeight);
        } finally {
            intrinsic = previous;
        }
    }

    private Tile measure(Node<A> node, int w, int h, String parent) {
        return measure(node, w, h, parent, 0);
    }

    private Tile measure(Node<A> node, int w, int h, String parent, int minHeight) {
        if (node == null) { throw new IllegalArgumentException(parent + " returned null from build"); }
        if (replacement != null && replacement.original(node)) {
            return measureReplacement(null, node, w, h, parent, minHeight);
        }
        String path = parent + "/" + name(node);
        if (++depth > 64) { throw new IllegalArgumentException(path + " exceeds nesting depth 64 (recursive component?)"); }
        Tile tile = switch (node) {
            case PartComponent.Replacement<A> change ->
                    measureReplacement(change, change.result(), w, h, path, minHeight);
            case PartComponent.Slot<A> slot -> {
                // A side slot can lift its own card's restriction, never an enclosing control's.
                var owner = slot.owner();
                boolean changed = slot.enabled() ? disabled.remove(owner) : disabled.add(owner);
                try {
                    var local = scope.withSize(w, h, intrinsic);
                    yield measure(slot.build(local), w, h, path, minHeight);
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
                var local = scope.withSize(w, h, intrinsic);
                yield measure(component.build(local), w, h, path, minHeight);
            }
            case Node.Grid<A> grid -> grid(grid, w, h, path);
            case Node.Flow<A> flow -> linear(flow, w, h, path);
            case Node.Fill<A> ignored -> throw new IllegalArgumentException(path + " requires a bounded row or column");
            case Node.Flexible<A> ignored -> throw new IllegalArgumentException(path + " requires a bounded row or column");
            case Node.Space<A> space -> new Tile(space.width(), space.height(), (x, y) -> {});
            case Node.Align<A> align -> {
                Tile child = measure(align.child(), w, h, path);
                yield aligned(align, child, intrinsic ? child.w : w, Math.max(minHeight, child.h));
            }
            case Node.Box<A> box -> box(box, w, h, path);
            case Node.Label<A> label -> label(label, w, h, path);
            case Node.Icon<A> icon -> new Tile(icon.size(), icon.size(),
                    (x, y) -> commands.add(new DrawCommand.Icon(icon.icon(), x, y, icon.size())));
            case Node.Target<A> target -> {
                Tile child = measure(target.child(), w, h, path, minHeight);
                boolean passive = !disabled.isEmpty();
                if (!fallback && !passive && target.action() != null && replacement != null) replacement.warn();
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
            case Node.Overlay<A> layer -> overlay(layer, w, h, path, minHeight);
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
        return new Tile(width, height, null, true, false, (w, h) -> aligned(align, child, w, h),
                content.offset(offset(align.horizontal(), width - content.w),
                        offset(align.vertical(), height - content.h)));
    }

    private Tile target(Node.Target<A> target, Tile child, boolean passive) {
        Resize resize = child.resize == null ? null : (w, h) -> target(target, child.expand(w, h), passive);
        return new Tile(child.w, child.h, child.box, child.aligned, child.alignLines, resize, (x, y) -> {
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

    static String name(Node<?> node) {
        Node<?> inner = node;
        while (inner instanceof Node.Target<?> target) inner = target.child();
        if (inner instanceof PartComponent<?, ?, ?> component) return component.name();
        if (inner instanceof PartComponent.Slot<?> slot) return slot.path();
        if (node instanceof Node.Flow<?> flow) { return flow.direction().name().toLowerCase(Locale.ROOT); }
        Class<?> type = node.getClass();
        if (type.isHidden()) type = type.getNestHost();
        String simple = type.getSimpleName();
        return simple.isEmpty() ? type.getName() : simple;
    }

    private Tile leaf(int w, int h, Function<Rect, DrawCommand> draw) {
        return new Tile(w, h, (x, y) -> commands.add(draw.apply(new Rect(x, y, w, h))));
    }

    private @Nullable Integer register(@Nullable A action) {
        if (action == null) { return null; }
        actions.add(action);
        return actions.size() - 1;
    }

    private Tile overlay(Node.Overlay<A> layer, int w, int h, String path, int minHeight) {
        if (!disabled.isEmpty()) return measure(layer.anchor(), w, h, path + ".anchor", minHeight);
        if (overlay) { throw new IllegalArgumentException(path + " allows only one Overlay per drawing"); }
        overlay = true;
        Tile anchor = measure(layer.anchor(), w, h, path + ".anchor", minHeight);
        Tile menu = measureIn(layer.popup(), width, height, path + ".popup", 0, false);
        return anchored(layer, anchor, menu, path);
    }

    private Tile anchored(Node.Overlay<A> layer, Tile anchor, Tile menu, String path) {
        Resize resize = anchor.resize == null ? null :
                (w, h) -> anchored(layer, anchor.expand(w, h), menu, path);
        return new Tile(anchor.w, anchor.h, anchor.box, anchor.aligned, anchor.alignLines, resize, (x, y) -> {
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
            int availableWidth = sw - at.x();
            Tile layer = measureIn(at.child(), availableWidth, availableHeight, child, availableHeight, false);
            layers.add(layer.inSlot(availableWidth, availableHeight, false, false).offset(at.x(), at.y()));
        }
        return group(sw, sh, layers);
    }

    private Tile box(Node.Box<A> box, int w, int h, String path) {
        Style s = box.style();
        int mx = fit(path, "marginLeft + marginRight", (long) s.marginLeft() + s.marginRight(), w);
        int my = fit(path, "marginTop + marginBottom", (long) s.marginTop() + s.marginBottom(), h);
        int outerW = limit(path, "width", s.width(), s.minWidth(), s.maxWidth(), w - mx);
        int outerH = limit(path, "height", s.height(), s.minHeight(), s.maxHeight(), h - my);
        int px = fit(path, "paddingLeft + paddingRight", (long) s.paddingLeft() + s.paddingRight(), outerW);
        int py = fit(path, "paddingTop + paddingBottom", (long) s.paddingTop() + s.paddingBottom(), outerH);
        Tile child = measureBoxContent(box, path, outerW - px, outerH - py, py);
        if (hasTextStyle(s) && s.toBuilder().textColor(null).fontSize(null).bold(null)
                .textAlign(null).maxLines(null).margin(0).build().equals(EMPTY)) {
            return mx == 0 && my == 0 ? child : inset(s, child, mx, my);
        }
        int bw = s.width() == 0 ? Math.max(s.minWidth(), child.w + px) : outerW;
        int bh = s.height() == 0 ? Math.max(s.minHeight(), child.h + py) : outerH;
        return sizedBox(s, child, bw, bh, outerW, outerH);
    }

    private static Tile inset(Style s, Tile child, int mx, int my) {
        Resize resize = child.resize == null ? null :
                (w, h) -> inset(s, child.expand(w - mx, h - my), mx, my);
        return new Tile(child.w + mx, child.h + my, child.bounds(s.marginLeft(), s.marginTop()),
                child.aligned, child.alignLines, resize, child.offset(s.marginLeft(), s.marginTop()));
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
        return new Tile(bw + mx, bh + my, bounds, false, false, resize, (x, y) -> {
            var rect = new Rect(x + s.marginLeft(), y + s.marginTop(), bw, bh);
            if (s.fill() != null || s.border() != null || s.shadow() || !hasTextStyle(s)) {
                commands.add(new DrawCommand.Box(rect, s));
            }
            Tile content = child.inSlot(bw - s.paddingLeft() - s.paddingRight(),
                    bh - s.paddingTop() - s.paddingBottom(), false, false);
            content.paint.at(rect.x() + s.paddingLeft(), rect.y() + s.paddingTop());
        });
    }

    private Tile measureBoxContent(Node.Box<A> box, String path, int w, int h, int py) {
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
        Tile child = measureIn(box.child(), w, h, path, minContentHeight, intrinsic && s.width() == 0);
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
                parts[i] = measureIn(nodes.get(i), w, h, child, 0, row || intrinsic);
                main = fit(child + "/" + name(nodes.get(i)), axis, (long) main + (row ? parts[i].w : parts[i].h), limit);
            }
        }
        if (weights != 0) {
            main += distribute(nodes, parts, row, limit - main, weights, w, h, path);
        }
        return alignChildren(flow, parts, row, main);
    }

    private Tile alignChildren(Node.Flow<A> flow, Tile[] parts, boolean row, int main) {
        int cross = 0;
        boolean alignLines = false;
        for (Tile part : parts) {
            cross = Math.max(cross, row ? part.h : part.w);
            alignLines |= part.alignLines;
        }
        return arrangeLinear(flow, parts, row, main, cross, !row && alignLines);
    }

    private Tile arrangeLinear(Node.Flow<A> flow, Tile[] parts, boolean row, int main, int cross, boolean alignLines) {
        boolean stretch = flow.crossAxis() == Node.Alignment.STRETCH;
        Resize resize = alignLines || stretch
                ? (w, h) -> arrangeLinear(flow, parts, row, main, row ? h : w, alignLines) : null;
        return new Tile(row ? main : cross, row ? cross : main, null, false, alignLines, resize, (x, y) -> {
            int start = 0;
            for (Tile measured : parts) {
                Tile part = row ? measured.inSlot(measured.w, cross, false, stretch)
                        : measured.inSlot(cross, measured.h, stretch, false);
                int shift = offset(flow.crossAxis(), cross - (row ? part.h : part.w));
                part.paint.at(x + (row ? start : shift), y + (row ? shift : start));
                start += (row ? part.w : part.h) + flow.gap();
            }
        });
    }

    private Tile measureFill(Node.Fill<A> fill, boolean row, int share, int w, int h, String path) {
        Tile child = measureIn(fill.child(), row ? share : w, row ? h : share, path, row ? 0 : share, !row && intrinsic);
        return filled(child, row ? share : child.w, row ? child.h : share);
    }

    private static Tile filled(Tile child, int w, int h) {
        Tile expanded = child.expand(w, h);
        return new Tile(w, h, null, child.aligned, child.alignLines, (width, height) -> filled(child, width, height), expanded.paint);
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
                parts[i] = measureIn(flexible.child(), row ? share : w, row ? h : share,
                        path + "[" + i + "]/Flexible", 0, row || intrinsic);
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
                cells[i] = measureIn(grid.children().get(start), cell, h - y, path + "[" + start + "]", 0, false);
                rowHeight = Math.max(rowHeight, cells[i].h);
                start++;
            }
            int x = 0;
            for (int i = 0; i < count; i++) {
                int cell = room / columns + (i < room % columns ? 1 : 0);
                Tile child = cells[i].inSlot(cell, rowHeight, grid.crossAxis() == Node.Alignment.STRETCH, false);
                paints.add(child.offset(x + offset(grid.crossAxis(), cell - child.w), y));
                x += cell + grid.gap();
            }
            y += rowHeight;
        }
        return group(w, y, paints);
    }

    private Tile label(Node.Label<A> source, int w, int h, String path) {
        var label = source.size(source.size() == null ? fontSize : source.size())
                .color(source.color() == null ? textColor : source.color())
                .bold(source.bold() == null ? bold : source.bold());
        var text = StyledText.read(scope.resolve().apply(label.text()));
        var lines = new LabelLines(label, scope, path, w, h, text, maxLines).split();
        int natural = lines.stream().mapToInt(LabelLines.Line::width).max().orElse(0);
        return lines(lines, label.size(), textAlign, natural);
    }

    private Tile lines(List<LabelLines.Line> lines, FontSize size, @Nullable Node.Alignment alignment, int span) {
        int step = size.pixels();
        Resize resize = alignment == null ? null : (w, h) -> lines(lines, size, alignment, w);
        return new Tile(span, lines.size() * step, null, false, alignment != null, resize, (x, y) -> {
            for (int i = 0; i < lines.size(); i++) {
                var line = lines.get(i);
                int left = alignment == null ? x : x + offset(alignment, span - line.width());
                int top = y + i * step;
                commands.add(new DrawCommand.Line(line.runs(), left, top, size));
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
