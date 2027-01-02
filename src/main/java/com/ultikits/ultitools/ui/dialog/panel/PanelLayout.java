package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.compat.SpriteText;
import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.ui.layout.BuildScope;
import com.ultikits.ultitools.ui.UiIcon;
import com.ultikits.ultitools.ui.dialog.*;
import java.util.*;
import java.util.function.IntUnaryOperator;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.*;
import net.kyori.adventure.text.format.*;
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
        return layout(resolve(model),null);
    }

    Result layout(DialogModel model, @Nullable BuildScope viewer) {
        var panel = model.theme() == null ? this : new PanelLayout(PanelTheme.from(model.theme()),widths);
        return panel.draw(model,viewer);
    }

    DialogModel resolve(DialogModel model) {
        if (model.theme() == null) return model;
        var resolved = theme.resolve(model.theme());
        if (resolved.equals(model.theme())) return model;
        return new DialogModel(model.title(), model.body(), model.inputs(), model.buttons(), model.exit(), model.kind(),
                model.escapeCloses(), model.icon(), model.summary(), model.status(), model.columns(), resolved);
    }

    /** @since 7.16.0 */
    @ApiStatus.Internal @ApiStatus.Experimental
    public record MessagePage(Page page, Component previous, Component next) {}

    List<MessagePage> messages(DialogModel model, @Nullable BuildScope viewer) {
        var resolved = resolve(model);
        var palette = resolved.theme() == null ? theme : PanelTheme.from(resolved.theme());
        return new MessagePanel(new PanelLayout(palette,widths),resolved,viewer).pages();
    }

    private Result draw(DialogModel model, @Nullable BuildScope viewer) {
        String part = "title";
        try {
            int cols = model.kind() == DialogModel.Kind.CONFIRMATION ? 2 : model.columns();
            if (cols < 1 || cols > 3 || model.buttons().size() > 60 || model.buttons().isEmpty())
                return new Result(null, null, "grid dimensions");
            boolean form = PanelPresenter.isForm(model);
            var parts = new WindowParts(this,model,viewer,form);
            Component title = parts.title(model).shadowColor(ShadowColor.none());
            if (form || model.escapeCloses() && model.kind() == DialogModel.Kind.CONFIRMATION)
                return new Result(null, title, null);
            try {
                part = "button or detail";
                var actions = new ArrayList<Action>();
                boolean exitOnly = model.kind() == DialogModel.Kind.EXIT_ONLY;
                for (var button : model.buttons()) actions.add(action(parts,button,cols,exitOnly ? -1 : actions.size()));
                Action exit = model.exit() == null ? null : action(parts,model.exit(),1,-1);
                part = "body";
                return new Result(new Page(title, body(model), 286, List.copyOf(actions), exit, cols, model.escapeCloses(),
                        exitOnly || model.kind() == DialogModel.Kind.NOTICE), null, null);
            } catch (PanelText.Unmeasurable unknown) {
                return new Result(null, title, "unsupported " + part + " text");
            }
        } catch (RuntimeException | LinkageError failure) {
            // A callback can throw with arbitrary dialog content in the message.
            if (failure instanceof PanelText.Unmeasurable || failure.getCause() instanceof PanelText.Unmeasurable)
                return new Result(null, null, "unsupported " + part + " text");
            String limit = part.equals("body") ? "body exceeds layout limits" : part + " does not fit";
            return new Result(null, null, limit);
        }
    }

    Component decoration(String key, String color) {
        return Component.translatable(PREFIX + key, "").font(Key.key("ultitools:" + FONT))
                .color(theme.colors().get(color)).shadowColor(ShadowColor.none()).decoration(TextDecoration.BOLD, false);
    }

    Component space(int width) { return decoration(Integer.toString(width), "panel"); }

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

    /** The image of an item, or {@code null} for air and where the server cannot send images. */
    public static @Nullable Component sprite(String name) {
        var tile = tile(name);
        return tile == null ? null : SpriteText.sprite(tile.atlas(), tile.sprite());
    }

    record Tile(Key atlas, Key sprite) {}

    static @Nullable Tile tile(String name) {
        if ("air".equals(name)) return null;
        name = PanelSprites.texture(name,SPRITES);
        String type = SPRITES.getProperty(name);
        return new Tile(Key.key("minecraft:" + type + "s"), Key.key("minecraft:" + type + "/" + name));
    }

    Component icon(UiIcon icon) {
        if (icon == null) return Component.empty();
        var object = switch (icon) {
            case UiIcon.Head head -> SpriteText.head(head.playerId());
            case UiIcon.Item item -> sprite(item.material().name().toLowerCase(Locale.ROOT));
        };
        return object == null ? Component.empty() : object.append(Component.space());
    }

    PanelText read(Component component) { return PanelText.read(component, widths); }

    Component render(PanelText text) {
        var value = text.render();
        return text.halves()%2 == 0 ? value : value.append(decoration("half", "panel"));
    }

    private @Nullable Component body(DialogModel model) {
        var lines = new ArrayList<PanelText>();
        boolean danger = model.buttons().stream().anyMatch(button ->
                button.role() instanceof ButtonRole.Yes && button.tone() == Tone.DANGER);
        if (model.status() != null) addLines(lines, model.status(), danger ? "danger-status" : "status");
        if (model.summary() != null) addLines(lines, model.summary(), "secondary");
        if (!lines.isEmpty() && !model.body().isEmpty()) lines.add(read(Component.empty()));
        for (var line : model.body()) addLines(lines, line, "text");
        if (lines.isEmpty()) return null;
        var result = Component.text().shadowColor(ShadowColor.none());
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

    private Action action(WindowParts parts, DialogModel.Button button, int cols, int index) {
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
        var content = parts.button(button,index,cols,label.render(),button.detail()==null ? null : detail.render());
        return new Action(content.shadowColor(ShadowColor.none()),
                tooltip == null ? null : tooltip.shadowColor(ShadowColor.none()),button.role(),width);
    }
}
