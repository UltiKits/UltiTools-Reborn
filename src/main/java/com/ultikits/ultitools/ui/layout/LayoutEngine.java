package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import static com.ultikits.ultitools.ui.layout.LayoutChecks.fit;

/** Measure once per occurrence, then record in paint order after parent offsets are known. */
final class LayoutEngine<A> {
    private static final int GAP = 4;
    private final BuildScope scope;
    private final int width;
    private final int height;
    private final List<DrawCommand> commands = new ArrayList<>();
    private final List<A> actions = new ArrayList<>();
    private boolean nativeControl;
    private boolean overlay;
    private boolean panel;
    private Runnable popup;
    private int used;
    private int depth;

    LayoutEngine(BuildScope scope, int height) {
        this.scope = scope;
        this.width = scope.width();
        this.height = height;
        LayoutChecks.size(height, "height");
    }

    private interface Paint { void at(int x, int y); }
    private record Tile(int w, int h, Paint paint) {
        Paint offset(int dx, int dy) { return (x, y) -> paint.at(x + dx, y + dy); }
    }

    Drawing<A> page(Layout<A> page) {
        int top = 0;
        panel = page.appearance() == Layout.Appearance.PANEL;
        if (panel) {
            var title = new Node.Label<A>(page.title(), FontSize.TITLE, null, true, Node.Overflow.ELLIPSIS);
            Tile heading = measure(title, width, height, "title");
            heading.paint.at(0, 0);
            top = fit("title", "height", Math.max(9, heading.h + GAP), height);
        }
        Tile footer = page.footer() == null ? null : measure(page.footer(), width, height - top, "footer");
        int reserved = footer == null ? 0 : fit("footer", "height", footer.h + GAP, height - top);
        Tile body = measure(page.root(), width, height - top - reserved, "root");
        body.paint.at(0, top);
        if (footer != null) { footer.paint.at(0, top + body.h + GAP); }
        return finish(top + body.h + reserved);
    }

    Drawing<A> record(Node<A> node) {
        Tile tile = measure(node, width, height, "root", true);
        tile.paint.at(0, 0);
        return finish(tile.h);
    }

    private Drawing<A> finish(int actualHeight) {
        used = actualHeight;
        if (popup != null) { popup.run(); }
        return new Drawing<>(commands, actions, used);
    }

    private Tile measure(Node<A> node, int w, int h, String parent) {
        return measure(node, w, h, parent, false);
    }

    private Tile measure(Node<A> node, int w, int h, String parent, boolean fixedHeight) {
        if (node == null) { throw new IllegalArgumentException(parent + " returned null from build"); }
        String path = parent + "/" + name(node);
        if (++depth > 64) { throw new IllegalArgumentException(path + " exceeds nesting depth 64 (recursive component?)"); }
        Tile tile = switch (node) {
            case UiComponent<A> component -> {
                var local = new BuildScope(scope.theme(), w, scope.locale(), scope.measure(), scope.resolve());
                yield measure(component.build(local), w, h, path, fixedHeight);
            }
            case Node.Flow<A> flow -> flow.direction() == Node.Direction.GRID
                    ? grid(flow, w, h, path) : linear(flow, w, h, path);
            case Node.Fill<A> ignored -> throw new IllegalArgumentException(path + " requires a bounded row or column");
            case Node.Space<A> space -> new Tile(space.width(), space.height(), (x, y) -> {});
            case Node.Align<A> align -> {
                Tile child = measure(align.child(), w, h, path);
                int slot = fixedHeight ? h : child.h;
                yield new Tile(w, slot, child.offset(offset(align.horizontal(), w - child.w),
                        offset(align.vertical(), slot - child.h)));
            }
            case Node.Box<A> box -> box(box, w, h, path);
            case Node.Label<A> label -> label(label, w, h, path);
            case Node.Icon<A> icon -> new Tile(icon.size(), icon.size(),
                    (x, y) -> commands.add(new DrawCommand.Icon(icon.icon(), x, y, icon.size())));
            case Node.Target<A> target -> {
                Tile child = measure(target.child(), w, h, path, fixedHeight);
                yield new Tile(child.w, child.h, (x, y) -> {
                    hit(new Rect(x, y, child.w, child.h), target.action(), target.name(), target.hint(), target.key());
                    child.paint.at(x, y);
                });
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

    private static String name(Node<?> node) {
        String simple = node.getClass().getSimpleName();
        return simple.isEmpty() ? node.getClass().getName() : simple;
    }

    private Tile leaf(int w, int h, Function<Rect, DrawCommand> draw) {
        return new Tile(w, h, (x, y) -> commands.add(draw.apply(new Rect(x, y, w, h))));
    }

    private void hit(Rect rect, A action, Text name, Text hint, String key) {
        commands.add(new DrawCommand.Hit(rect, action == null ? null : actions.size(), name, hint, key));
        if (action != null) { actions.add(action); }
    }

    private Tile overlay(Node.Overlay<A> layer, int w, int h, String path) {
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
                hit(new Rect(0, 0, width, panel ? used : height), layer.dismissAction(), layer.dismissName(), null, null);
                hit(new Rect(left, top, menu.w, menu.h), null, layer.dismissName(), null, null);
                menu.paint.at(left, top);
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
            layers.add(measure(at.child(), sw - at.x(), sh - at.y(), child, true).offset(at.x(), at.y()));
        }
        return group(sw, sh, layers);
    }

    private Tile box(Node.Box<A> box, int w, int h, String path) {
        Style s = box.style();
        int outerW = s.width() == 0 ? w : fit(path, "width", s.width(), w);
        int outerH = s.height() == 0 ? h : fit(path, "height", s.height(), h);
        int pad = fit(path, "padding", 2L * s.padding(), Math.min(outerW, outerH));
        Tile child = measure(box.child(), outerW - pad, outerH - pad, path, s.height() != 0);
        int bw = s.width() == 0 ? child.w + pad : outerW;
        int bh = s.height() == 0 ? child.h + pad : outerH;
        return new Tile(bw, bh, (x, y) -> {
            commands.add(new DrawCommand.Box(new Rect(x, y, bw, bh), s.fill(), s.border(), s.radius(), s.shadow()));
            child.paint.at(x + s.padding(), y + s.padding());
        });
    }

    private static int offset(Node.Alignment align, int slack) {
        return switch (align) {
            case START -> 0;
            case CENTER -> slack / 2;
            case END -> slack;
        };
    }

    private static Tile group(int w, int h, List<Paint> paints) {
        return new Tile(w, h, (x, y) -> paints.forEach(p -> p.at(x, y)));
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
            if (nodes.get(i) instanceof Node.Fill<A> fill) {
                weights += fill.weight();
            } else {
                String child = path + "[" + i + "]";
                parts[i] = measure(nodes.get(i), w, h, child);
                main = fit(child + "/" + name(nodes.get(i)), axis, (long) main + (row ? parts[i].w : parts[i].h), limit);
            }
        }
        if (weights != 0) {
            int remaining = limit - main;
            int[] shares = new int[count];
            int extra = remaining;
            for (int i = 0; i < count; i++) {
                if (nodes.get(i) instanceof Node.Fill<A> fill) {
                    shares[i] = (int) ((long) remaining * fill.weight() / weights);
                    extra -= shares[i];
                }
            }
            for (int i = 0; i < count; i++) {
                if (nodes.get(i) instanceof Node.Fill<A> fill) {
                    int share = shares[i] + (extra-- > 0 ? 1 : 0);
                    Tile child = measure(fill.child(), row ? share : w, row ? h : share,
                            path + "[" + i + "]/Fill", !row);
                    parts[i] = new Tile(row ? share : child.w, row ? child.h : share, child.paint);
                }
            }
            main = limit;
        }
        int cross = 0;
        for (Tile part : parts) { cross = Math.max(cross, row ? part.h : part.w); }
        int start = 0;
        List<Paint> paints = new ArrayList<>();
        for (Tile part : parts) {
            int shift = offset(flow.crossAxis(), cross - (row ? part.h : part.w));
            paints.add(row ? part.offset(start, shift) : part.offset(shift, start));
            start += (row ? part.w : part.h) + flow.gap();
        }
        return group(row ? main : cross, row ? cross : main, paints);
    }

    private Tile grid(Node.Flow<A> grid, int w, int h, String path) {
        int columns = grid.columns();
        int room = w - fit(path, "width", (columns - 1L) * grid.gap(), w);
        List<Paint> paints = new ArrayList<>();
        int y = 0;
        for (int start = 0; start < grid.children().size();) {
            if (start > 0) { y = fit(path, "height", (long) y + grid.gap(), h); }
            int rowHeight = 0;
            int x = 0;
            int count = Math.min(columns, grid.children().size() - start);
            for (int i = 0; i < count; i++) {
                int cell = room / columns + (i < room % columns ? 1 : 0);
                Tile child = measure(grid.children().get(start), cell, h - y, path + "[" + start + "]");
                paints.add(child.offset(x + offset(grid.crossAxis(), cell - child.w), y));
                rowHeight = Math.max(rowHeight, child.h);
                x += cell + grid.gap();
                start++;
            }
            y += rowHeight;
        }
        return group(w, y, paints);
    }

    private Tile label(Node.Label<A> label, int w, int h, String path) {
        var text = new LabelLines(label, scope.measure(), path, w, h);
        List<String> lines = text.split(scope.resolve().apply(label.text()));
        int color = label.color() == null ? scope.theme().text() : label.color();
        int step = label.size().pixels();
        return new Tile(lines.stream().mapToInt(text::width).max().orElse(0), lines.size() * step, (x, y) -> {
            for (int i = 0; i < lines.size(); i++) {
                commands.add(new DrawCommand.Line(lines.get(i), x, y + i * step, label.size(), color, label.bold()));
            }
        });
    }
}
