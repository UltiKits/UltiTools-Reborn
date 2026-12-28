package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.ui.UiIcon;
import com.ultikits.ultitools.ui.dialog.*;
import java.util.*;
import java.util.function.IntUnaryOperator;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.*;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.*;
import net.kyori.adventure.text.object.ObjectContents;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import static com.ultikits.ultitools.ui.dialog.panel.PanelPack.*;

/** Pure layout. A failed layout must be presented using the original model. */
@ApiStatus.Internal
public record PanelLayout(PanelTheme theme, IntUnaryOperator widths) {
    @ApiStatus.Internal
    public record Page(Component body, int width, List<Action> actions, @Nullable Action exit,
                       int columns, boolean escapeCloses) {}
    @ApiStatus.Internal
    public record Action(Component label, @Nullable Component tooltip, ButtonRole role, int width) {}
    @ApiStatus.Internal
    public record Result(@Nullable Page page, @Nullable String reason) {}

    public PanelLayout(PanelTheme theme) { this(theme, PanelText.defaults()); }

    public Result layout(DialogModel model) {
        try {
            if (!model.inputs().isEmpty() || model.buttons().getFirst().role() instanceof ButtonRole.Submit)
                return new Result(null, "form");
            if (model.escapeCloses() && model.kind() != DialogModel.Kind.MULTI_ACTION)
                return new Result(null, "native Escape action");
            int size = model.buttons().size();
            int cols = model.kind() == DialogModel.Kind.CONFIRMATION ? 2 : model.columns();
            if (cols < 1 || cols > 3 || size > 60) return new Result(null, "grid dimensions");
            var actions = new ArrayList<Action>();
            for (int i = 0; i < size; i++) {
                int start = i - i%cols;
                actions.add(action(model.buttons().get(i), cols, i%cols, Math.min(size-start, cols), start+cols >= size));
            }
            Action exit = model.exit() == null ? null : action(model.exit(), 1, 0, 1, true);
            return new Result(new Page(body(model), WIDTH, List.copyOf(actions), exit, cols, model.escapeCloses()), null);
        } catch (RuntimeException failure) {
            return new Result(null, Objects.toString(failure.getMessage(), "layout failed"));
        }
    }

    private Component decoration(String key, String color) {
        return Component.translatable(PREFIX + key, "").font(Key.key("ultitools:panel"))
                .color(theme.colors().get(color)).shadowColor(ShadowColor.none()).decoration(TextDecoration.BOLD, false);
    }

    private Component space(int width) { return decoration(Integer.toString(width), "panel"); }

    private static final Properties SPRITES = spriteTable();

    private static Properties spriteTable() {
        var sprites = new Properties();
        try (var in = PanelLayout.class.getResourceAsStream("/panel-sprites.properties")) {
            sprites.load(Objects.requireNonNull(in));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        return sprites;
    }

    static ObjectContents sprite(String name) {
        String type = SPRITES.getProperty(name);
        if (type == null) throw new IllegalArgumentException("no static sprite");
        return ObjectContents.sprite(Key.key("minecraft:" + type + "s"), Key.key("minecraft:" + type + "/" + name));
    }

    private Component icon(UiIcon icon) {
        if (icon == null) return Component.empty();
        var object = switch (icon) {
            case UiIcon.Head head -> ObjectContents.playerHead(head.playerId());
            case UiIcon.Item item -> sprite(item.material().name().toLowerCase(Locale.ROOT));
        };
        return Component.object(object).append(Component.space());
    }

    private PanelText read(Component component) { return PanelText.read(component, widths); }

    private Component body(DialogModel model) {
        var lines = new ArrayList<PanelText>();
        if (model.status() != null) lines.addAll(read(model.status()).wrap(278));
        if (model.summary() != null) lines.addAll(read(model.summary().colorIfAbsent(theme.colors().get("secondary"))).wrap(278));
        for (var line : model.body()) {
            lines.addAll(read(line).wrap(278));
            if (lines.size() > 128) throw new IllegalArgumentException("too many lines");
        }
        if (lines.size() > 128) throw new IllegalArgumentException("too many lines");
        int iconWidth = model.icon() == null ? 0 : 12;
        var full = read(model.title());
        var title = full.clip(278-iconWidth, widths);
        var heading = title.render().colorIfAbsent(theme.colors().get("text"));
        if (title != full) heading = heading.hoverEvent(HoverEvent.showText(model.title()));
        var result = Component.text().append(decoration("top", "border"), decoration("pad", "panel"),
                decoration(lines.isEmpty() ? "END" : "BODY", "panel"), icon(model.icon()), heading,
                space(286-iconWidth-title.width()));
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            result.append(Component.newline(), decoration(i+1 == lines.size() ? "END" : "BODY", "panel"),
                    line.render().colorIfAbsent(theme.colors().get("text")), space(286-line.width()));
        }
        return result.build();
    }

    private Action action(DialogModel.Button button, int cols, int column, int count, boolean last) {
        int w = buttonWidth(cols);
        int available = w-16-(button.icon() == null ? 0 : 12);
        var full = read(button.label());
        var suffix = read(button.detail() == null ? Component.empty() : button.detail());
        if (button.tooltip() != null) read(button.tooltip());
        var detail = suffix.clip(available/2, widths);
        int gap = button.detail() == null ? 0 : 10;
        var label = full.clip(available-detail.width()-gap, widths);
        Component tooltip = button.tooltip();
        if (label != full || detail != suffix) {
            var all = Component.text().append(button.label());
            if (button.detail() != null) all.append(Component.text(" \u00b7 "), button.detail());
            if (tooltip != null) all.append(Component.newline(), tooltip);
            tooltip = all.build();
        }
        var result = Component.text().append(decoration(bandKey(cols, column, count, last), "panel"),
                decoration("b"+cols, button.tone().name().toLowerCase(Locale.ROOT)),
                space(8-w/2), icon(button.icon()), label.render().colorIfAbsent(theme.colors().get("text")));
        int remaining = available-label.width()-detail.width();
        if (button.detail() != null) {
            result.append(Component.text(" \u00b7 "), space(remaining-gap),
                    detail.render().colorIfAbsent(theme.colors().get("secondary")));
            remaining = 0;
        }
        result.append(space(remaining+8-w/2));
        return new Action(result.build(), tooltip, button.role(), w);
    }
}
