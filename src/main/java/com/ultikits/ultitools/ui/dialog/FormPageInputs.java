package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.layout.PartComponent;
import com.ultikits.ultitools.ui.layout.FormPart;
import com.ultikits.ultitools.ui.layout.Node;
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
    static final int WIDTH = Layout.contentWidth() - 10;
    private static final LayoutFonts FONTS = LayoutFonts.INSTANCE;

    private FormPageInputs() {}

    static <A> DialogModel packed(DialogModel plain, PanelLayout.Page page, DialogModel.Button leave, Theme theme,
                              FormPage<A> root, BuildScope scope, LayoutRenderer renderer, List<A> actions) {
        var hints = new ArrayList<Component>();
        var inputs = new ArrayList<DialogModel.Input>();
        var anchors = ControlSkin.anchors(root);
        // Let the very next widget color each track, so that it is complete as soon as possible while scrolling.
        if (renderer.sheet()) anchors.set(0,plain.inputs().size());
        for (var field : plain.inputs()) {
            inputs.add(nativeInput(field, inputs.size(), root, scope, renderer, hints, theme, anchors));
        }
        var submit = plain.buttons().getFirst();
        var skin = new ControlSkin(theme);
        cover(skin,root,inputs.size(),false,theme,anchors,0);
        submit = new DialogModel.Button(skin.finish().append(page.actions().getFirst().label()), null, submit.role());
        for (var hint : renderer.takeClippedLabels())
            if (!hints.contains(hint)) hints.add(hint);
        var exit = new DialogModel.Button(page.exit().label(), hints.isEmpty() ? null : Component.join(net.kyori.adventure.text.JoinConfiguration.newlines(), hints), leave.role());
        var buttons = new ArrayList<DialogModel.Button>();
        buttons.add(submit);
        for (var entry : root.controls().entrySet()) {
            int index = actions.size();
            Component face;
            try {
                face = renderer.control(entry.getValue(), scope, actions);
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("below/" + entry.getKey() + " (278 by 15): " + ex.getMessage(), ex);
            }
            ButtonRole role = actions.size() == index ? new ButtonRole.Disabled() : new ButtonRole.Control(index, entry.getKey());
            buttons.add(new DialogModel.Button(face, null, role));
        }
        checkSize(inputs, page, buttons, exit);
        // Every drawn form leaves here, so this covers the plate, all faces and all text at once.
        return new DialogModel(unreserved(page.title()), List.of(unreserved(page.body())),
                inputs.stream().map(FormPageInputs::unreserved).toList(), buttons.stream().map(FormPageInputs::unreserved).toList(),
                unreserved(exit), DialogModel.Kind.MULTI_ACTION, plain.escapeCloses());
    }

    /** The client writes typed text and character counts, and their shadows, in these colors. The controls shader recolors or hides them. */
    private static final Set<Integer> RESERVED = Set.of(0xe0e0e0, 0x383838, 0xa0a0a0, 0x282828);

    /** Moves each reserved color by one step of blue. */
    private static Component unreserved(Component text) {
        var color = text.color();
        if (color != null && RESERVED.contains(color.value())) text = text.color(TextColor.color(color.value()+1));
        if (text.hoverEvent() != null && text.hoverEvent().value() instanceof Component hint)
            text = text.hoverEvent(unreserved(hint));
        return text.children().isEmpty() ? text : text.children(text.children().stream().map(FormPageInputs::unreserved).toList());
    }

    private static DialogModel.Button unreserved(DialogModel.Button button) {
        return new DialogModel.Button(unreserved(button.label()), button.tooltip() == null ? null : unreserved(button.tooltip()), button.role());
    }

    private static DialogModel.Input unreserved(DialogModel.Input input) {
        return switch (input) {
            case DialogModel.Text t -> new DialogModel.Text(t.key(),unreserved(t.label()),t.initial(),t.maxLength(),t.maxLines(),t.panelWidth());
            case DialogModel.Toggle t -> new DialogModel.Toggle(t.key(),unreserved(t.label()),t.initial());
            case DialogModel.Single s -> new DialogModel.Single(s.key(),unreserved(s.label()),s.options().stream()
                    .map(o -> new DialogModel.Option(o.id(),unreserved(o.display()),o.initial())).toList());
            case DialogModel.Range r -> new DialogModel.Range(r.key(),unreserved(r.label()),r.start(),r.end(),r.step(),r.initial(),
                    r.panelWidth(),r.labelFormat());
        };
    }

    private static void cover(ControlSkin skin, FormPage<?> root, int index, boolean text, Theme theme,
                              BitSet anchors, int offset) {
        int delta = text ? 30 : 36;
        int center = text ? root.width(index)/2 : offset;
        for (int i=index-1; i>=0; i--, delta+=30) {
            var input = root.form().inputs().get(i);
            if (input instanceof com.ultikits.ultitools.ui.TextInput field) {
                int height = FormPage.boxHeight(field.maxLines());
                skin.previousText(delta + height - 20,center,root,i,height);
                break;
            }
            if (!(input instanceof com.ultikits.ultitools.ui.SliderInput)) break;
            skin.previousSlider(delta,center,root.track(i,theme.accent()),root.width(i));
            if (anchors.get(i)) break;
        }
    }

    private static int width4(Component label) {
        return label.children().stream().mapToInt(run -> advance(PlainTextComponentSerializer.plainText().serialize(run),
                run.hasDecoration(TextDecoration.BOLD))).sum();
    }

    private static <A> DialogModel.Input nativeInput(DialogModel.Input field, int index, FormPage<A> root,
                                           BuildScope scope, LayoutRenderer renderer, List<Component> hints, Theme theme, BitSet anchors) {
        int width = root.width(index);
        boolean wideSlider = field instanceof DialogModel.Range && width != 110;
        var caption = fieldCaption(field,index,root,scope,renderer,hints,wideSlider,anchors.get(index));
        var label = caption.display();
        if (field instanceof DialogModel.Text text) {
            var skin = new ControlSkin(theme);
            cover(skin,root,index,true,theme,anchors,0);
            if (renderer.sheet())
                label = renderer.fieldBackground(root,index,theme,FormPage.boxHeight(text.maxLines())).append(label);
            return new DialogModel.Text(text.key(),skin.finish().append(label),text.initial(),text.maxLength(),text.maxLines(),width);
        }
        if (field instanceof DialogModel.Range range) {
            if (anchors.get(index)) return anchoredSlider(range,caption,root,index,theme,anchors);
            if (wideSlider) return new DialogModel.Range(range.key(),Component.text("  ").append(label),
                    range.start(),range.end(),range.step(),range.initial(),width);
            // Vanilla centers value + label. A negative advance centers the value at +106.
            var skin = new ControlSkin(theme);
            skin.text(-250,label,caption.advance());
            return new DialogModel.Range(range.key(),skin.finish().append(ControlSkin.move(-212)),
                    range.start(),range.end(),range.step(),range.initial(),width);
        }
        return options(field,index,root,scope,renderer,hints,caption,theme,anchors);
    }

    // The client centers the complete formatted string. Two copies of the number cancel
    // its variable width at the start of the caption. Trailing vanilla spaces (4px each)
    // put the second copy outside the scroll container's scissor, even for negative values.
    private static DialogModel.Range anchoredSlider(DialogModel.Range range, Caption<?> caption, FormPage<?> root,
                                                    int index, Theme theme, BitSet anchors) {
        int width = root.width(index);
        // In a long form the caption starts and the number ends just inside the two end positions of the handle.
        boolean filled = width == FormPage.FILLED_TRACK;
        int right = width == 110 ? 146 : filled ? width/2-10 : 96-width/2;
        var skin = new ControlSkin(theme);
        cover(skin,root,index,false,theme,anchors,-right);
        skin.text(width == 110 ? -144-right : filled ? -2*right : 4,caption.display(),caption.advance());
        int padding = 96;
        var label = skin.finish().append(ControlSkin.move(-2*right-4*padding));
        return new DialogModel.Range(range.key(),label,range.start(),range.end(),range.step(),range.initial(),
                width,"%2$s%1$s%2$s"+" ".repeat(padding));
    }

    private record Caption<A>(Component display, int advance, Node<A> content) {}

    private static <A> Caption<A> fieldCaption(DialogModel.Input field, int index, FormPage<A> root,
                                               BuildScope scope, LayoutRenderer renderer, List<Component> hints,
                                               boolean wideSlider, boolean anchor) {
        int slot = wideSlider && anchor ? root.width(index)-104 : root.captionWidth(index);
        Text name = root.form().inputs().get(index).label();
        Node<A> original = Node.<A>text(scope.singleLine(name)).overflow(Node.Overflow.ELLIPSIS);
        Node<A> replacement = root.face(scope.withSize(slot,10),index,FormPart.LABEL,-1,original);
        if (field instanceof DialogModel.Text || field instanceof DialogModel.Range) {
            var part = field instanceof DialogModel.Text ? FormPart.INPUT : FormPart.TRACK;
            var decorated = root.face(scope.withSize(slot,10),index,part,-1,Objects.requireNonNullElse(replacement,original));
            if (decorated != null) replacement = decorated;
        }
        // Let vanilla center the value and caption together. A full-width drawn slot
        // shifts the value under the thumb and would paint bold text in two passes.
        if (wideSlider && replacement instanceof Node.Box<A> box && box.child() == original) {
            var style = box.style();
            var type = com.ultikits.ultitools.ui.layout.Style.builder().textColor(style.textColor()).bold(style.bold());
            if (style.equals(type.build())) {
                var text = scope.resolve().apply(name);
                if (style.textColor() != null) text = text.color(TextColor.color(style.textColor()));
                if (style.bold() != null) text = text.decoration(TextDecoration.BOLD,style.bold());
                replacement = Node.text(Text.literal(text));
            }
        }
        return captionBody(scope,renderer,hints,wideSlider,slot,name,replacement);
    }

    private static boolean simpleCaption(Node<?> node) {
        return node == null || node instanceof Node.Label<?> l
                && l.size() == null && l.color() == null && l.bold() == null;
    }

    private static <A> Caption<A> captionBody(BuildScope scope, LayoutRenderer renderer, List<Component> hints,
                                               boolean wideSlider, int slot, Text name, Node<A> replacement) {
        var theme = scope.theme();
        boolean simple = simpleCaption(replacement);
        Text captionText = replacement instanceof Node.Label<A> l ? l.text() : name;
        var label = simple ? caption(scope.resolve().apply(captionText),slot,
                wideSlider ? NamedTextColor.WHITE : TextColor.color(theme.text()),hints,true)
                : renderer.caption(replacement,scope,slot);
        int advance = simple ? width4(label) : wideSlider ? slot*4 : 0;
        Component display = wideSlider && !simple ? label.append(ControlSkin.move(slot)) : label;
        Node<A> body = simple ? Node.<A>text(scope.singleLine(captionText)).overflow(Node.Overflow.ELLIPSIS) : replacement;
        return new Caption<>(display,advance,Node.box(com.ultikits.ultitools.ui.layout.Style.builder().maxWidth(slot).build(),body));
    }

    private static <A> DialogModel.Input options(DialogModel.Input field, int index, FormPage<A> root,
                                                  BuildScope scope, LayoutRenderer renderer, List<Component> hints,
                                                  Caption<A> caption, Theme theme, BitSet anchors) {
        var options = field instanceof DialogModel.Toggle toggle
                ? List.of(new DialogModel.Option("false",Component.empty(),!toggle.initial()),
                          new DialogModel.Option("true",Component.empty(),toggle.initial()))
                : ((DialogModel.Single)field).options();
        var result = new ArrayList<DialogModel.Option>();
        for (var option : options) {
            var skin = new ControlSkin(theme);
            cover(skin,root,index,false,theme,anchors,0);
            skin.face();
            var part = field instanceof DialogModel.Toggle ? FormPart.TOGGLE : FormPart.CHOICE;
            var display = PaperDialogPresenter.label(option.display(),option.detail());
            var graphic = graphic(caption.content(),part,option.id().equals("true"),display,theme);
            var face = root.face(scope.withSize(WIDTH,20),index,part,result.size(),graphic);
            var label = caption.display();
            int advance = caption.advance();
            if (face instanceof Node.Box<A> box && box.child() == graphic) {
                var style = box.style();
                var frame = Node.<A>box(style,Node.space(0,0));
                if (!style.equals(com.ultikits.ultitools.ui.layout.Style.builder().width(WIDTH).height(20).build()))
                    skin.text(0,renderer.option(frame,scope,part),0);
                var type = PartComponent.inherit(com.ultikits.ultitools.ui.layout.Style.builder(),style).build();
                if (!type.equals(com.ultikits.ultitools.ui.layout.Style.builder().build())) {
                    label = renderer.caption(Node.box(type,caption.content()),scope,root.captionWidth(index));
                    advance = 0;
                }
            } else if (face != null) {
                var content = renderer.option(face,scope,part);
                result.add(new DialogModel.Option(option.id(),skin.finish().append(content),option.initial()));
                continue;
            }
            skin.text(-130,label,advance);
            if (field instanceof DialogModel.Toggle) skin.toggle(option.id().equals("true"));
            else {
                var color = TextColor.color(theme.accent());
                var value = caption(display,76,color,hints);
                skin.text(78-Math.round(width4(value)/8f),value,width4(value));
                skin.text(26,caption(Component.text("<"),12,color,hints),advance("<"));
                skin.text(124,caption(Component.text(">"),12,color,hints),advance(">"));
            }
            result.add(new DialogModel.Option(option.id(),skin.finish(),option.initial()));
        }
        return new DialogModel.Single(field.key(),caption.display(),result);
    }

    private static <A> Node<A> graphic(Node<A> label, FormPart part, boolean on, Component display, Theme theme) {
        var layers = new ArrayList<Node.At<A>>();
        layers.add(Node.at(9,6,label));
        if (part == FormPart.TOGGLE) {
            var rail = com.ultikits.ultitools.ui.layout.Style.builder().width(34).height(14).radius(7)
                    .fill(on ? theme.accent() : theme.muted()).build();
            var knob = com.ultikits.ultitools.ui.layout.Style.builder().width(10).height(10).radius(5)
                    .fill(theme.surface()).build();
            layers.add(Node.at(234,3,Node.box(rail,Node.space(0,0))));
            layers.add(Node.at(on ? 256 : 236,5,Node.box(knob,Node.space(0,0))));
        } else {
            layers.add(Node.at(165,6,Node.text(Text.plain("<"))));
            layers.add(Node.at(263,6,Node.text(Text.plain(">"))));
            var value = Node.<A>text(Text.literal(display)).overflow(Node.Overflow.ELLIPSIS);
            layers.add(Node.at(179,6,Node.box(com.ultikits.ultitools.ui.layout.Style.builder().width(76)
                    .textAlign(Node.Alignment.CENTER).build(),value)));
        }
        return Node.stack(WIDTH,20,layers);
    }

    // Include native content that is absent from the canvas renderer's message budget.
    private static void checkSize(List<DialogModel.Input> inputs, PanelLayout.Page page,
                                  List<DialogModel.Button> buttons, DialogModel.Button leave) {
        long size = bytes(page.title()) + bytes(page.body()) + buttons.stream().mapToLong(b -> bytes(b.label())).sum() + bytes(leave.label());
        long faces = size;
        if (leave.tooltip() != null) size += bytes(leave.tooltip());
        for (var button : buttons) if (button.tooltip() != null) size += bytes(button.tooltip());
        long tips = size - faces;
        for (var field : inputs) {
            size += bytes(field.label());
            // Only the extra ASCII format bytes are new to the existing component budget.
            if (field instanceof DialogModel.Range range)
                size += range.labelFormat().length() - DialogModel.Range.DEFAULT_FORMAT.length();
            if (field instanceof DialogModel.Text text) size += bytes(Component.text(text.initial()));
            if (field instanceof DialogModel.Single single) {
                for (var option : single.options())
                    size += bytes(PaperDialogPresenter.label(option.display(), option.detail()));
            }
        }
        if (size > LayoutRenderer.FormSize.LIMIT)
            throw new LayoutRenderer.FormSize(size, "body=" + bytes(page.body())
                + ", title and buttons=" + (faces-bytes(page.body())) + ", tooltips=" + tips
                + ", fields=" + (size-faces-tips) + " bytes");
    }

    private static long bytes(Component component) {
        return GsonComponentSerializer.gson().serialize(component).getBytes(StandardCharsets.UTF_8).length;
    }

    private record Span(String text, TextColor color, boolean bold) {}

    private static Component caption(Component original, int width, TextColor fallback, List<Component> hints) {
        return caption(original,width,fallback,hints,false);
    }

    private static Component caption(Component original, int width, TextColor fallback, List<Component> hints, boolean styled) {
        var spans = new ArrayList<Span>();
        var weights = new ArrayDeque<Boolean>();
        weights.push(false);
        var colors = new ArrayDeque<TextColor>();
        colors.push(fallback);
        ComponentFlattener.basic().flatten(original, new FlattenerListener() {
            @Override public void pushStyle(Style style) {
                colors.push(Objects.requireNonNullElse(style.color(), colors.peek()));
                var bold = style.decoration(TextDecoration.BOLD);
                weights.push(styled && (bold == TextDecoration.State.NOT_SET ? weights.peek() : bold == TextDecoration.State.TRUE));
            }
            @Override public void popStyle(Style style) { colors.pop(); weights.pop(); }
            @Override public void component(String text) {
                spans.add(new Span(text.replace('\n', ' ').replace('\r', ' '), colors.peek(),weights.peek()));
            }
        });
        var output = Component.text().shadowColor(ShadowColor.none()).decoration(TextDecoration.BOLD, false);
        int remaining = width * 4;
        boolean shortened = spans.stream().mapToInt(s -> advance(s.text(),s.bold())).sum() > remaining;
        if (shortened) {
            hints.add(original);
            remaining -= advance("…",styled);
        }
        for (var span : spans) {
            String text = span.text();
            if (advance(text,span.bold()) > remaining) {
                int end = 0;
                while (end < text.length()) {
                    int next = text.offsetByCodePoints(end, 1);
                    remaining -= advance(text.substring(end, next),span.bold());
                    if (remaining < 0) break;
                    end = next;
                }
                text = text.substring(0, end) + "…";
            } else remaining -= advance(text,span.bold());
            for (var run : FONTS.runs(text, FontSize.BODY, false, 0))
                output.append(Component.text(run.text(), span.color()).font(run.font()).decoration(TextDecoration.BOLD,span.bold()));
            if (remaining < 0) break;
        }
        return output.build();
    }

    private static int advance(String text, boolean bold) {
        // Native bold adds one logical pixel to each glyph's advance.
        return advance(text) + (bold ? 4*text.codePointCount(0,text.length()) : 0);
    }

    private static int advance(String text) {
        return FONTS.runs(text, FontSize.BODY, false, 0).stream().mapToInt(LayoutFonts.Run::advance4).sum();
    }
}
