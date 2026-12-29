package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.ui.UiIcon;
import com.ultikits.ultitools.ui.dialog.*;
import java.util.*;
import java.util.function.IntUnaryOperator;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.*;
import net.kyori.adventure.text.format.*;
import net.kyori.adventure.text.object.ObjectContents;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import static com.ultikits.ultitools.ui.dialog.panel.PanelPack.*;

/** Pure layout. A failed layout must be presented using the original model. */
@ApiStatus.Internal
public record PanelLayout(PanelTheme theme, IntUnaryOperator widths) {
    @ApiStatus.Internal
    public record Page(Component title, @Nullable Component body, int width, List<Action> actions, @Nullable Action exit,
                       int columns, boolean escapeCloses, boolean notice) {}
    @ApiStatus.Internal
    public record Action(Component label, @Nullable Component tooltip, ButtonRole role, int width) {}
    @ApiStatus.Internal
    public record Result(@Nullable Page page, @Nullable Component nativeTitle, @Nullable String reason) {}

    public PanelLayout(PanelTheme theme) { this(theme, PanelText.defaults()); }

    public Result layout(DialogModel model) {
        return model.theme() == null ? draw(model) : new PanelLayout(PanelTheme.from(model.theme()), widths).draw(model);
    }

    private Result draw(DialogModel model) {
        try {
            int cols = model.kind() == DialogModel.Kind.CONFIRMATION ? 2 : model.columns();
            if (cols < 1 || cols > 3 || model.buttons().size() > 60 || model.buttons().isEmpty())
                return new Result(null, null, "grid dimensions");
            Component title = title(model);
            if (!model.inputs().isEmpty() || model.buttons().stream().anyMatch(button -> button.role() instanceof ButtonRole.Submit)
                    || model.escapeCloses() && model.kind() == DialogModel.Kind.CONFIRMATION)
                return new Result(null, title, null);
            try {
                var actions = model.buttons().stream().map(button -> action(button, cols, false)).toList();
                Action exit = model.exit() == null ? null : action(model.exit(), 1, true);
                return new Result(new Page(title, body(model), 286, actions, exit, cols, model.escapeCloses(),
                        model.kind() == DialogModel.Kind.NOTICE), null, null);
            } catch (PanelText.Unmeasurable unknown) {
                return new Result(null, title, null);
            }
        } catch (RuntimeException failure) {
            return new Result(null, null, Objects.toString(failure.getMessage(), "layout failed"));
        }
    }

    private Component decoration(String key, String color) {
        return Component.translatable(PREFIX + key, "").font(Key.key("ultitools:" + FONT))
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

    public static @Nullable ObjectContents sprite(String name) {
        String type = SPRITES.getProperty(name);
        if (type == null) return null;
        return ObjectContents.sprite(Key.key("minecraft:" + type + "s"), Key.key("minecraft:" + type + "/" + name));
    }

    private Component icon(UiIcon icon) {
        if (icon == null) return Component.empty();
        var object = switch (icon) {
            case UiIcon.Head head -> ObjectContents.playerHead(head.playerId());
            case UiIcon.Item item -> sprite(item.material().name().toLowerCase(Locale.ROOT));
        };
        return object == null ? Component.empty() : Component.object(object).append(Component.space());
    }

    private PanelText read(Component component) { return PanelText.read(component, widths); }

    private Component render(PanelText text) {
        var value = text.render();
        return text.halves()%2 == 0 ? value : value.append(decoration("half", "panel"));
    }

    private Component title(DialogModel model) {
        var icon = icon(model.icon());
        var heading = read(model.title().decorate(TextDecoration.BOLD));
        int width = heading.width() + (icon.equals(Component.empty()) ? 0 : 12);
        if (width > 256 || heading.glyphs().stream().anyMatch(glyph -> glyph.ch() == '\n'))
            throw new IllegalArgumentException("title does not fit");
        // Center the even-width title plus the native 10px gap and 20px warning button.
        int offset = (width+1)/2 + 15 - WIDTH/2 + 1;
        return Component.empty().append(space(offset)).append(decoration("sheet", "panel"))
                .append(decoration("frame", "border")).append(space(-offset)).append(icon)
                .append(render(heading).colorIfAbsent(theme.colors().get("text"))).append(space(width%2));
    }

    private @Nullable Component body(DialogModel model) {
        var lines = new ArrayList<PanelText>();
        var first = model.buttons().getFirst();
        boolean danger = first.role() instanceof ButtonRole.Yes && first.tone() == Tone.DANGER;
        if (model.status() != null) addLines(lines, model.status(), danger ? "danger-status" : "status");
        if (model.summary() != null) addLines(lines, model.summary(), "secondary");
        if (!lines.isEmpty() && !model.body().isEmpty()) lines.add(read(Component.empty()));
        for (var line : model.body()) addLines(lines, line, "text");
        if (lines.isEmpty()) return null;
        var result = Component.text();
        for (var line : lines) {
            if (!result.children().isEmpty()) result.append(Component.newline());
            result.append(space(4), render(line), space(274-line.width()));
        }
        return result.build();
    }

    private void addLines(List<PanelText> lines, Component content, String color) {
        lines.addAll(read(content.colorIfAbsent(theme.colors().get(color))).wrap(270));
        if (lines.size() > 128) throw new IllegalArgumentException("too many lines");
    }

    private Action action(DialogModel.Button button, int cols, boolean footer) {
        int width = buttonWidth(cols);
        var icon = icon(button.icon());
        int available = width-16-(icon.equals(Component.empty()) ? 0 : 12);
        var full = read(button.label());
        var suffix = read(button.detail() == null ? Component.empty() : button.detail());
        var detail = suffix.clip(available/2, widths);
        int gap = button.detail() == null ? 0 : 8;
        var label = full.clip(available-detail.width()-gap, widths);
        Component tooltip = button.tooltip();
        if (label != full || detail != suffix) {
            var all = Component.text().append(button.label());
            if (button.detail() != null) all.append(Component.text(" \u00b7 "), button.detail());
            if (tooltip != null) all.append(Component.newline(), tooltip);
            tooltip = all.build();
        }
        String face = button.tone() == Tone.DANGER ? "danger-button" : "button";
        var base = theme.colors().get(face);
        var shine = TextColor.color(Math.min(255, base.red()+16), Math.min(255, base.green()+16), Math.min(255, base.blue()+16));
        var result = Component.text();
        if (footer) result.append(decoration("footer", "border"));
        result.append(space(1-width/2), decoration("stripe", button.tone().name().toLowerCase(Locale.ROOT)),
                decoration("shine"+cols, face).color(shine), decoration("face"+cols, face),
                space(5), icon, render(label).colorIfAbsent(theme.colors().get("text")));
        int remaining = available-label.width()-detail.width();
        if (button.detail() != null) {
            result.append(Component.text("  "), space(remaining-gap),
                    render(detail).colorIfAbsent(theme.colors().get("detail")));
            remaining = 0;
        }
        result.append(space(remaining+8-width/2));
        return new Action(result.build(), tooltip, button.role(), width);
    }
}
