package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.layout.BuildScope;
import com.ultikits.ultitools.ui.layout.FormPage;
import com.ultikits.ultitools.ui.dialog.layout.LayoutRenderer;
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
        return packed(plain, page, leave, theme, null, null, null, new ArrayList<>());
    }

    static <A> DialogModel packed(DialogModel plain, PanelLayout.Page page, DialogModel.Button leave, Theme theme,
                              FormPage<A> root, BuildScope scope, LayoutRenderer renderer, List<A> actions) {
        var hints = new ArrayList<Component>();
        var inputs = new ArrayList<DialogModel.Input>();
        for (var field : plain.inputs()) {
            if (page.exit()!=null) {
                inputs.add(panel(field, inputs.size(), root, scope, renderer, hints));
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
            cover(skin,root,inputs.size(),false,theme);
            submit = new DialogModel.Button(skin.finish().append(page.actions().getFirst().label()), null, submit.role());
            leave = new DialogModel.Button(page.exit().label(), hints.isEmpty() ? null : Component.join(net.kyori.adventure.text.JoinConfiguration.newlines(), hints), leave.role());
            var buttons = new ArrayList<DialogModel.Button>();
            buttons.add(submit);
            for (var entry : root.controls().entrySet()) {
                var face = new ControlSkin(theme);
                face.face();
                var role = new ButtonRole.Control(actions.size(), entry.getKey());
                buttons.add(new DialogModel.Button(face.finish().append(renderer.control(entry.getValue(), scope, actions)), null, role));
            }
            checkSize(inputs, page, buttons, leave);
            return new DialogModel(page.title(), List.of(page.body()), inputs, buttons, leave,
                    DialogModel.Kind.MULTI_ACTION, true);
        }
        checkSize(inputs, page, List.of(submit), leave);
        return new DialogModel(page.title(), List.of(page.body()), inputs, List.of(submit, leave), null,
                DialogModel.Kind.CONFIRMATION, true);
    }

    private static void cover(ControlSkin skin, FormPage<?> root, int index, boolean text, Theme theme) {
        int delta = text ? 30 : 36;
        int center = text ? 97 : 0;
        for (int i=index-1; i>=0; i--, delta+=30) {
            var input = root.form().inputs().get(i);
            if (input instanceof com.ultikits.ultitools.ui.TextInput)
                skin.previousText(delta,center,root,i);
            if (!(input instanceof com.ultikits.ultitools.ui.SliderInput)) break;
            skin.previousSlider(delta,center,root.track(i,theme.accent()));
        }
    }

    private static int width4(Component label) {
        return advance(PlainTextComponentSerializer.plainText().serialize(label));
    }

    private static DialogModel.Input panel(DialogModel.Input field, int index, FormPage<?> root,
                                           BuildScope scope, LayoutRenderer renderer, List<Component> hints) {
        var theme = scope.theme();
        int width = 194;
        var label = caption(scope.resolve().apply(root.label(index)),field instanceof DialogModel.Range ? 65
                : field instanceof DialogModel.Text ? width : field instanceof DialogModel.Toggle ? 206 : 152,
                TextColor.color(theme.text()),hints);
        if (field instanceof DialogModel.Text text) {
            var skin = new ControlSkin(theme);
            cover(skin,root,index,true,theme);
            return new DialogModel.Text(text.key(),skin.finish().append(label),text.initial(),text.maxLength(),text.maxLines(),width);
        }
        if (field instanceof DialogModel.Range range) {
            // Vanilla centers value + label. A negative advance centers the value at +106.
            var skin = new ControlSkin(theme);
            skin.text(-250,label,width4(label));
            return new DialogModel.Range(range.key(),skin.finish().append(ControlSkin.move(-212)),
                    range.start(),range.end(),range.step(),range.initial(),110);
        }
        var options = field instanceof DialogModel.Toggle toggle
                ? List.of(new DialogModel.Option("false",Component.empty(),!toggle.initial()),
                          new DialogModel.Option("true",Component.empty(),toggle.initial()))
                : ((DialogModel.Single)field).options();
        var result = new ArrayList<DialogModel.Option>();
        for (var option : options) {
            var skin = new ControlSkin(theme);
            cover(skin,root,index,false,theme);
            skin.face();
            if (!root.faces(index).isEmpty()) {
                var content = renderer.control(root.faces(index).get(result.size()), scope);
                result.add(new DialogModel.Option(option.id(),skin.finish().append(content),option.initial()));
                continue;
            }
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
                                  List<DialogModel.Button> buttons, DialogModel.Button leave) {
        long size = bytes(page.title()) + bytes(page.body()) + buttons.stream().mapToLong(b -> bytes(b.label())).sum() + bytes(leave.label());
        if (leave.tooltip() != null) size += bytes(leave.tooltip());
        for (var button : buttons) if (button.tooltip() != null) size += bytes(button.tooltip());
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
