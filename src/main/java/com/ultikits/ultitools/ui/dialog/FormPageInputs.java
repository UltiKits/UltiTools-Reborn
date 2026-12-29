package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.dialog.layout.LayoutFonts;
import com.ultikits.ultitools.ui.dialog.panel.PanelLayout;
import com.ultikits.ultitools.ui.layout.FontSize;
import com.ultikits.ultitools.ui.layout.Theme;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.flattener.ComponentFlattener;
import net.kyori.adventure.text.flattener.FlattenerListener;
import net.kyori.adventure.text.format.*;

/** Keep the form mapper's positional keys, initial values and option identifiers. */
final class FormPageInputs {
    static final int WIDTH = Layout.CONTENT_WIDTH - 10;
    private static final LayoutFonts FONTS = LayoutFonts.INSTANCE;

    private FormPageInputs() {}

    static DialogModel packed(DialogModel plain, PanelLayout.Page page, DialogModel.Button leave, Theme theme) {
        var hints = new ArrayList<Component>();
        var inputs = new ArrayList<DialogModel.Input>();
        for (var field : plain.inputs()) {
            int available = switch (field) {
                case DialogModel.Text _ -> WIDTH;
                case DialogModel.Toggle _ -> WIDTH - 17 - 4;
                default -> WIDTH - 80; // Room for the current value and button padding.
            };
            // Sliders and option buttons draw their captions on the native dark control.
            var color = field instanceof DialogModel.Range || field instanceof DialogModel.Single
                    ? NamedTextColor.WHITE : TextColor.color(theme.text());
            var label = caption(field.label(), available, color, hints);
            inputs.add(switch (field) {
                case DialogModel.Text f -> new DialogModel.Text(f.key(), label, f.initial(), f.maxLength(), f.maxLines());
                case DialogModel.Toggle f -> new DialogModel.Toggle(f.key(), label, f.initial());
                case DialogModel.Single f -> new DialogModel.Single(f.key(), label, f.options());
                case DialogModel.Range f -> new DialogModel.Range(f.key(), label, f.start(), f.end(), f.step(), f.initial());
            });
        }
        var submit = plain.buttons().getFirst();
        if (!hints.isEmpty()) submit = new DialogModel.Button(submit.label(),
                Component.join(net.kyori.adventure.text.JoinConfiguration.newlines(), hints), submit.role());
        if (page.exit() != null) {
            submit = new DialogModel.Button(page.actions().getFirst().label(), submit.tooltip(), submit.role());
            leave = new DialogModel.Button(page.exit().label(), null, leave.role());
            checkSize(inputs, page, submit, leave);
            return new DialogModel(page.title(), List.of(page.body()), inputs, List.of(submit), leave,
                    DialogModel.Kind.MULTI_ACTION, true);
        }
        checkSize(inputs, page, submit, leave);
        return new DialogModel(page.title(), List.of(page.body()), inputs, List.of(submit, leave), null,
                DialogModel.Kind.CONFIRMATION, true);
    }

    // Include native content that is absent from the canvas renderer's message budget.
    private static void checkSize(List<DialogModel.Input> inputs, PanelLayout.Page page,
                                  DialogModel.Button submit, DialogModel.Button leave) {
        long size = bytes(page.title()) + bytes(page.body()) + bytes(submit.label()) + bytes(leave.label());
        if (submit.tooltip() != null) size += bytes(submit.tooltip());
        for (var field : inputs) {
            size += bytes(field.label());
            if (field instanceof DialogModel.Text text) size += bytes(Component.text(text.initial()));
            if (field instanceof DialogModel.Single single) {
                for (var option : single.options())
                    size += bytes(PaperDialogPresenter.label(option.display(), option.detail()));
            }
        }
        if (size > 262144) throw new IllegalArgumentException("Form page exceeds 256 KiB");
    }

    private static long bytes(Component component) {
        return GsonComponentSerializer.gson().serialize(component).getBytes(StandardCharsets.UTF_8).length;
    }

    private record Span(String text, TextColor color) {}

    private static Component caption(Component original, int width, TextColor fallback, List<Component> hints) {
        var spans = new ArrayList<Span>();
        var colors = new ArrayDeque<TextColor>();
        colors.push(fallback);
        ComponentFlattener.basic().flatten(original, new FlattenerListener() {
            @Override public void pushStyle(Style style) { colors.push(Objects.requireNonNullElse(style.color(), colors.peek())); }
            @Override public void popStyle(Style style) { colors.pop(); }
            @Override public void component(String text) {
                spans.add(new Span(text.replace('\n', ' ').replace('\r', ' '), colors.peek()));
            }
        });
        var output = Component.text().shadowColor(ShadowColor.none()).decoration(TextDecoration.BOLD, false);
        int remaining = width * 4;
        boolean shortened = spans.stream().mapToInt(s -> advance(s.text())).sum() > remaining;
        if (shortened) {
            hints.add(original);
            remaining -= advance("…");
        }
        for (var span : spans) {
            String text = span.text();
            if (advance(text) > remaining) {
                int end = 0;
                while (end < text.length()) {
                    int next = text.offsetByCodePoints(end, 1);
                    remaining -= advance(text.substring(end, next));
                    if (remaining < 0) break;
                    end = next;
                }
                text = text.substring(0, end) + "…";
            } else remaining -= advance(text);
            for (var run : FONTS.runs(text, FontSize.BODY, false, 0))
                output.append(Component.text(run.text(), span.color()).font(run.font()));
            if (remaining < 0) break;
        }
        return output.build();
    }

    private static int advance(String text) {
        return FONTS.runs(text, FontSize.BODY, false, 0).stream().mapToInt(LayoutFonts.Run::advance4).sum();
    }
}
