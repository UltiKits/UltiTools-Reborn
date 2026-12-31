package com.ultikits.ultitools.ui.dialog;

import com.google.gson.JsonElement;
import com.ultikits.ultitools.ui.dialog.panel.PanelLayout;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * NBT writes each string separately with DataOutput.writeUTF. Let the session log the
 * failure with the owner's name, without retaining the rejected text in the exception.
 * @since 7.16.0
 */
@ApiStatus.Internal
@ApiStatus.Experimental
public final class DialogTextLimit extends IllegalArgumentException {
    private static final long serialVersionUID = 1L;
    private static final int LIMIT = 65_535;

    private DialogTextLimit(long bytes) {
        super("Dialog text is " + bytes + " modified UTF-8 bytes. Split it into strings of at most " + LIMIT + " bytes.");
    }

    static void check(DialogModel model, Component title) {
        component(title);
        component(model.status());
        component(model.summary());
        model.body().forEach(DialogTextLimit::component);
        model.inputs().forEach(DialogTextLimit::input);
        model.buttons().forEach(DialogTextLimit::button);
        if (model.exit() != null) button(model.exit());
    }

    static void check(PanelLayout.Page page) {
        component(page.title());
        component(page.body());
        page.actions().forEach(DialogTextLimit::action);
        if (page.exit() != null) action(page.exit());
    }

    private static void action(PanelLayout.Action action) {
        component(action.label());
        component(action.tooltip());
    }

    private static void button(DialogModel.Button button) {
        component(button.label());
        component(button.detail());
        component(button.tooltip());
    }

    private static void input(DialogModel.Input field) {
        component(field.label());
        string(field.key());
        switch (field) {
            case DialogModel.Text text -> string(text.initial());
            case DialogModel.Range range -> string(range.labelFormat());
            case DialogModel.Toggle _ -> { /* Only the label and key are strings. */ }
            case DialogModel.Single single -> {
                for (var option : single.options()) {
                    string(option.id());
                    component(option.display());
                    component(option.detail());
                }
            }
        }
    }

    private static void component(@Nullable Component value) {
        if (value == null) return;
        // Stay allocation-free for ordinary labels and the panel's spacing glyphs.
        if (value.hoverEvent() != null || value.clickEvent() != null || value.insertion() != null) {
            encoded(GsonComponentSerializer.gson().serializeToTree(value));
            return;
        }
        if (value instanceof TextComponent text) {
            string(text.content());
        } else if (value instanceof TranslatableComponent key && key.arguments().isEmpty()) {
            string(key.key());
            string(key.fallback());
        } else {
            encoded(GsonComponentSerializer.gson().serializeToTree(value));
            return;
        }
        if (value.font() != null) string(value.font().asString());
        value.children().forEach(DialogTextLimit::component);
    }

    // Inspect individual values, including translation arguments and hover text, without
    // counting JSON syntax, escapes or sibling components towards the string limit.
    private static void encoded(JsonElement part) {
        if (part.isJsonObject()) {
            for (var entry : part.getAsJsonObject().entrySet()) {
                string(entry.getKey());
                encoded(entry.getValue());
            }
        } else if (part.isJsonArray()) {
            part.getAsJsonArray().forEach(DialogTextLimit::encoded);
        } else if (part.isJsonPrimitive() && part.getAsJsonPrimitive().isString()) {
            string(part.getAsString());
        }
    }

    private static void string(@Nullable String text) {
        if (text == null || text.length() <= LIMIT / 3) return;
        long bytes = text.length();
        for (int i = 0; i < text.length(); i++) {
            char unit = text.charAt(i);
            if (unit > 0x7ff) bytes += 2;
            else if (unit == 0 || unit > 0x7f) bytes++;
        }
        if (bytes > LIMIT) throw new DialogTextLimit(bytes);
    }
}
