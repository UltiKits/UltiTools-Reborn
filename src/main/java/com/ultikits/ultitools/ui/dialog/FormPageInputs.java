package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.dialog.layout.ControlSkin;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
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
            if (page.exit()!=null) {
                var previous = inputs.isEmpty() ? null : plain.inputs().get(inputs.size()-1);
                inputs.add(panel(field,previous,theme,hints));
                continue;
            }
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
            var skin = new ControlSkin(theme);
            cover(skin,plain.inputs().getLast(),false);
            submit = new DialogModel.Button(skin.finish().append(page.actions().getFirst().label()), submit.tooltip(), submit.role());
            leave = new DialogModel.Button(page.exit().label(), null, leave.role());
            checkSize(inputs, page, submit, leave);
            return new DialogModel(page.title(), List.of(page.body()), inputs, List.of(submit), leave,
                    DialogModel.Kind.MULTI_ACTION, true);
        }
        checkSize(inputs, page, submit, leave);
        return new DialogModel(page.title(), List.of(page.body()), inputs, List.of(submit, leave), null,
                DialogModel.Kind.CONFIRMATION, true);
    }

    private static void cover(ControlSkin skin, DialogModel.Input prior, boolean text) {
        if (prior instanceof DialogModel.Text) skin.previousText(text);
        if (prior instanceof DialogModel.Range) skin.previousSlider(text);
    }

    private static int width4(Component label) {
        return advance(PlainTextComponentSerializer.plainText().serialize(label));
    }

    private static DialogModel.Input panel(DialogModel.Input field, DialogModel.Input prior, Theme theme, List<Component> hints) {
        boolean light = theme.equals(Theme.LIGHT);
        int width = light ? 194 : WIDTH;
        var label = caption(field.label(),field instanceof DialogModel.Range ? (light ? 61 : 52) : field instanceof DialogModel.Text ? width : 152,
                TextColor.color(theme.text()),hints);
        if (field instanceof DialogModel.Text text) {
            var skin = new ControlSkin(theme);
            cover(skin,prior,true);
            return new DialogModel.Text(text.key(),skin.finish().append(label),text.initial(),text.maxLength(),text.maxLines(),width);
        }
        if (field instanceof DialogModel.Range range) {
            // Vanilla centers value + label. A negative advance centers the value at +106.
            var skin = new ControlSkin(theme);
            skin.text(-250,label,width4(label));
            return new DialogModel.Range(range.key(),skin.finish().append(ControlSkin.move(-212)),
                    range.start(),range.end(),range.step(),range.initial(),light ? 110 : 128);
        }
        var options = field instanceof DialogModel.Toggle toggle
                ? List.of(new DialogModel.Option("false",Component.empty(),!toggle.initial()),
                          new DialogModel.Option("true",Component.empty(),toggle.initial()))
                : ((DialogModel.Single)field).options();
        var result = new ArrayList<DialogModel.Option>();
        for (var option : options) {
            var skin = new ControlSkin(theme);
            cover(skin,prior,false);
            skin.face();
            skin.text(-130,label,width4(label));
            if (field instanceof DialogModel.Toggle) skin.toggle(option.id().equals("true"));
            else {
                var color = TextColor.color(theme.accent());
                var value = caption(PaperDialogPresenter.label(option.display(),option.detail()),76,color,hints);
                skin.text(78-Math.round(width4(value)/8f),value,width4(value));
                skin.text(26,caption(Component.text("<"),12,color,hints),advance("<"));
                skin.text(124,caption(Component.text(">"),12,color,hints),advance(">"));
            }
            result.add(new DialogModel.Option(option.id(),skin.finish(),option.initial()));
        }
        return new DialogModel.Single(field.key(),label,result);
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
