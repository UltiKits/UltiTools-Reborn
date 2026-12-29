package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.ui.dialog.ButtonRole;
import com.ultikits.ultitools.ui.dialog.DialogModel;
import com.ultikits.ultitools.ui.layout.BuildScope;
import com.ultikits.ultitools.ui.dialog.DialogTicket;
import com.ultikits.ultitools.ui.dialog.PaperDialogPresenter;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

@ApiStatus.Internal
public final class PanelPresenter {
    private final PanelLayout layout;
    private final PaperDialogPresenter paper = new PaperDialogPresenter();

    public PanelPresenter(PanelTheme theme) { layout = new PanelLayout(theme); }

    /** Returns null on success or the reason to use the plain presenter before sending anything. */
    public @Nullable String tryShow(Player player, DialogModel model, DialogTicket ticket) {
        return tryShow(player,model,ticket,null);
    }

    @Nullable String tryShow(Player player, DialogModel model, DialogTicket ticket, @Nullable BuildScope viewer) {
        var result = layout.layout(model,viewer);
        if (result.reason() != null) return result.reason();
        if (result.nativeTitle() != null) paper.showNative(player, nativeText(model), ticket, result.nativeTitle());
        else paper.showPanel(player, result.page(), ticket);
        return null;
    }

    /** Reject dynamic text before the form renderer can flatten a translation or discard a hover. */
    public static void checkFormText(DialogModel model) {
        checkLabel(model.title());
        for (var line : PaperDialogPresenter.body(model)) checkLabel(line);
        for (var button : model.buttons()) checkLabel(button.label());
        if (model.exit() != null) checkLabel(model.exit().label());
        for (var field : model.inputs()) {
            checkLabel(field.label());
            if (field instanceof DialogModel.Single choice)
                for (var option : choice.options()) checkLabel(PaperDialogPresenter.label(option.display(), option.detail()));
        }
    }

    static void checkLabel(Component label) {
        for (var glyph : PanelText.read(label, PanelText.defaults()).glyphs()) {
            var style = glyph.style();
            if (style.hasDecoration(TextDecoration.STRIKETHROUGH) || style.hasDecoration(TextDecoration.UNDERLINED)
                    || style.hasDecoration(TextDecoration.ITALIC)) throw new PanelText.Unmeasurable();
        }
    }

    static boolean isForm(DialogModel model) {
        return !model.inputs().isEmpty() || model.buttons().stream().anyMatch(b -> b.role() instanceof ButtonRole.Submit);
    }

    private static DialogModel.Button nativeButton(DialogModel.Button button) {
        var label = PaperDialogPresenter.label(button.label(),button.detail()).shadowColor(ShadowColor.none());
        var hint = button.tooltip() == null ? null : button.tooltip().shadowColor(ShadowColor.none());
        return new DialogModel.Button(label,hint,button.role(),button.tone(),button.icon(),null);
    }

    private static DialogModel nativeText(DialogModel model) {
        if (!isForm(model)) {
            var body = PaperDialogPresenter.body(model).stream()
                    .map(line -> model.theme() == null ? line : line.colorIfAbsent(TextColor.color(model.theme().text())))
                    .map(line -> line.shadowColor(ShadowColor.none())).toList();
            return new DialogModel(model.title(),body,model.inputs(),
                    model.buttons().stream().map(PanelPresenter::nativeButton).toList(),
                    model.exit() == null ? null : nativeButton(model.exit()),model.kind(),model.escapeCloses(),
                    model.icon(),null,null,model.columns(),model.theme());
        }
        if (model.theme() == null) return model;
        var ink = TextColor.color(model.theme().text());
        var body = model.body().stream().map(line -> line.colorIfAbsent(ink)).toList();
        var inputs = model.inputs().stream().<DialogModel.Input>map(field -> switch (field) {
            case DialogModel.Text t -> new DialogModel.Text(t.key(), t.label().colorIfAbsent(ink),
                    t.initial(), t.maxLength(), t.maxLines(), t.panelWidth());
            case DialogModel.Toggle t -> new DialogModel.Toggle(t.key(), t.label().colorIfAbsent(ink), t.initial());
            // The client paints these labels on dark buttons, outside the themed plate.
            case DialogModel.Single s -> s;
            case DialogModel.Range r -> r;
        }).toList();
        return new DialogModel(model.title(), body, inputs, model.buttons(), model.exit(), model.kind(),
                model.escapeCloses(), model.icon(), model.summary() == null ? null : model.summary().colorIfAbsent(ink),
                model.status() == null ? null : model.status().colorIfAbsent(ink), model.columns(), model.theme());
    }
}
