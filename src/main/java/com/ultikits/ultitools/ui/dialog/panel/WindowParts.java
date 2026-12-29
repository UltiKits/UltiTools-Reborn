package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.ui.UiIcon;
import com.ultikits.ultitools.ui.dialog.DialogModel;
import com.ultikits.ultitools.ui.dialog.layout.*;
import com.ultikits.ultitools.ui.layout.*;
import java.util.*;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

import static com.ultikits.ultitools.ui.layout.Node.Alignment.*;

/** One preflight per dialog. Paper owns scrolling, the button grid and every hit target. */
final class WindowParts {
    private static final PageParts<Void,LayoutPart,LayoutPart.State> PAGE =
            new PageParts.Builder<Void,LayoutPart,LayoutPart.State>().build();
    private static final PageParts<Void,ButtonPart,ControlState> BUTTON =
            new PageParts.Builder<Void,ButtonPart,ControlState>().build();
    private static final Style EMPTY = Style.builder().build();
    private final LayoutRenderer renderer = new LayoutRenderer(LayoutFonts.INSTANCE,LayoutSprites.INSTANCE);
    private final PanelLayout panel;
    private final LayoutPart.State page;
    private final BuildScope scope;
    private final Style plate;

    private int headingWidth;

    WindowParts(PanelLayout panel, DialogModel model, BuildScope viewer, boolean form) {
        this.panel = panel;
        page = new LayoutPart.State(Text.literal(model.title()));
        // A form here has already failed its own preflight. Never retry its callbacks.
        Theme theme = form || model.theme() == null ? panel.theme().formTheme() : model.theme();
        scope = BuildScope.of(theme,288,viewer == null ? Locale.ROOT : viewer.locale(),LayoutFonts.INSTANCE,text -> {
            if (viewer == null && !(text instanceof Text.Literal))
                throw new IllegalArgumentException("missing message resolver");
            var value = text instanceof Text.Literal literal ? literal.component() : viewer.resolve().apply(text);
            try { PanelPresenter.checkLabel(value); }
            catch (PanelText.Unmeasurable ex) { throw new IllegalArgumentException("unsupported window text",ex); }
            return value;
        });
        plate = PageParts.plate(PAGE.style(theme,LayoutPart.PLATE,page,
                Style.builder().fill(color("panel")).border(color("border"))));
    }

    private int color(String key) { return panel.theme().colors().get(key).value(); }

    private BuildScope nativeScope() {
        return BuildScope.of(scope.theme(),288,scope.locale(),(runs,size) -> line(runs).width(),scope.resolve());
    }

    private PanelText line(List<DrawCommand.Run> runs) {
        var text = Component.text();
        for (var run : runs) text.append(Component.text(run.text(),TextColor.color(run.color()))
                .decoration(TextDecoration.BOLD,run.bold()));
        return panel.read(text.build());
    }

    Component title(DialogModel model) {
        var style = PAGE.style(scope.theme(),LayoutPart.TITLE,page,
                Style.builder().bold(true).textColor(color("text")).textAlign(CENTER));
        var local = scope.withSize(256,20);
        var content = withIcon(model.icon(),Node.<Void>text(page.title()).overflow(Node.Overflow.ELLIPSIS));
        var rendered = PAGE.node(local,LayoutPart.TITLE,page,EMPTY,content);
        boolean flat = content.equals(rendered)
                && style.equals(Style.builder().bold(style.bold()).textColor(style.textColor()).textAlign(CENTER).build());
        var centered = aligned(style,Node.box(style,rendered));
        var heading = slot(centered,256,flat ? commands -> flatRow(commands,0) : null);
        // The native title is centered together with a 10px gap and a 20px warning button.
        int half = flat ? (headingWidth+1)/2 : 128;
        int offset = half + 15 - PanelPack.WIDTH/2 + 1;
        var result = Component.text().append(panel.space(offset));
        appendPlate(result);
        result.append(panel.space(-offset));
        if (!flat) result.append(panel.space(half));
        return result.append(heading).append(panel.space(flat ? headingWidth%2 : half)).build();
    }

    private void appendPlate(TextComponent.Builder result) {
        if (plate.fill()!=null) result.append(panel.decoration("sheet","panel").color(TextColor.color(plate.fill())));
        if (plate.border()!=null && plate.borderWidth()>0)
            result.append(panel.decoration("frame","border").color(TextColor.color(plate.border())));
        if (!plate.equals(Style.builder().fill(plate.fill()).border(plate.border()).build()))
            result.append(panel.space(162),renderer.windowPlate(plate,scope.theme()),panel.space(-162));
    }

    private Node<Void> withIcon(UiIcon icon, Node<Void> content) {
        return panel.icon(icon).equals(Component.empty()) ? content : Node.row(4,Node.icon(icon,8),content);
    }

    Component button(DialogModel.Button button, int index, int cols, Component label, Component detail) {
        boolean leave = index < 0;
        int width = PanelPack.buttonWidth(cols);
        var state = ControlState.builder(Text.literal(button.label())).index(index).tone(button.tone()).clickable(true).build();
        var local = scope.withSize(width,20);
        int fill = color(button.tone() == Tone.DANGER ? "danger-button" : "button");
        var base = buttonStyle(width,color("text"),fill);
        var frame = BUTTON.style(scope.theme(),ButtonPart.BODY,state,base);
        if (leave) frame = PAGE.style(scope.theme(),LayoutPart.LEAVE,page,frame.toBuilder());
        var type = BUTTON.style(scope.theme(),ButtonPart.LABEL,state);
        var text = BUTTON.node(local,ButtonPart.LABEL,state,EMPTY,Node.text(Text.literal(label)));
        if (!type.equals(EMPTY)) text = Node.box(type,text);
        var content = withIcon(button.icon(),text);
        if (detail!=null) content = Node.row(8,Node.fill(content),Node.<Void>text(Text.literal(detail)).color(color("detail")));
        var stripe = Node.<Void>box(Style.builder().fill(color(state.tone().name().toLowerCase(Locale.ROOT))).build(),
                Node.space(2,Math.max(1,Math.min(18,(frame.height()==0 ? 20 : frame.height())-frame.paddingTop()-frame.paddingBottom()))));
        var row = Node.align(START,CENTER,Node.row(5,stripe,Node.fill(content)));
        // Both renderers replace the contents of one native slot. Apply its frame exactly once.
        var rendered = BUTTON.node(local,ButtonPart.BODY,state,EMPTY,row);
        if (leave) rendered = PAGE.node(local,LayoutPart.LEAVE,page,EMPTY,rendered);
        var face = Node.box(frame,rendered == row ? row : aligned(frame,rendered));
        boolean flat = rendered == row && flatButton(frame,text,width);
        var value = slot(face,width,flat ? commands -> flatRow(commands,cols) : null);
        return leave ? footer(value) : value;
    }

    private Component footer(Component value) {
        if (plate.border()==null || plate.borderWidth()==0) return value;
        // A child of the decoration would inherit its bitmap-only font.
        var edge = panel.decoration("footer","border").color(TextColor.color(plate.border()));
        return Component.empty().append(edge).append(value);
    }

    private static Node<Void> aligned(Style style, Node<Void> content) {
        return Node.align(Objects.requireNonNullElse(style.textAlign(),CENTER),CENTER,content);
    }

    private static boolean flatButton(Style frame, Node<Void> text, int width) {
        return simpleLabel(text) && frame.fill()!=null && frame.equals(buttonStyle(width,frame.textColor(),frame.fill()).build());
    }

    private static Style.Builder buttonStyle(int width, Integer ink, int fill) {
        return Style.builder().width(width).height(20).paddingLeft(1).paddingRight(8).textColor(ink).fill(fill);
    }

    private static boolean simpleLabel(Node<Void> content) {
        var node = content;
        if (node instanceof Node.Box<Void> box && box.style().equals(Style.builder().textColor(box.style().textColor())
                .bold(box.style().bold()).build())) node = box.child();
        return node instanceof Node.Label<Void> label && (label.size()==null || label.size()==FontSize.BODY);
    }

    private Component slot(Node<Void> node, int width, Function<List<DrawCommand>,Component> compact) {
        var result = renderer.window(node,compact == null ? scope : nativeScope(),width,compact);
        if (!renderer.takeClippedLabels().isEmpty()) throw new IllegalArgumentException("window part does not fit");
        return result;
    }

    /** Encode measured commands with the native font and the pack's fixed-size button tiles. */
    private Component flatRow(List<DrawCommand> commands, int cols) {
        var result = Component.text();
        int cursor = 144;
        boolean label = false;
        for (var command : commands) {
            switch (command) {
                case DrawCommand.Box box -> {
                    if (box.fill()==null) continue;
                    var base = TextColor.color(box.fill());
                    if (box.rect().width()==2) {
                        result.append(panel.space(box.rect().x()-cursor),panel.decoration("stripe","default").color(base));
                        cursor = box.rect().x()+2;
                    } else {
                        var shine = TextColor.color(Math.min(255,base.red()+16),Math.min(255,base.green()+16),
                                Math.min(255,base.blue()+16));
                        cursor = box.rect().x()+3;
                        result.append(panel.space(cursor-144),panel.decoration("shine"+cols,"button").color(shine),
                                panel.decoration("face"+cols,"button").color(base));
                    }
                }
                case DrawCommand.Icon icon -> {
                    if (cols!=0) result.append(panel.space(icon.x()-cursor));
                    else headingWidth += 12;
                    result.append(panel.icon(icon.icon()));
                    cursor = icon.x()+12;
                }
                case DrawCommand.Line line -> {
                    var run = line(line.runs());
                    if (label && cols==0) throw new IllegalArgumentException("multiline window title");
                    if (label) {
                        result.append(Component.text("  "));
                        cursor += 8;
                    }
                    if (cols!=0) result.append(panel.space(line.x()-cursor));
                    else headingWidth += run.width();
                    result.append(panel.render(run));
                    cursor = line.x()+run.width();
                    label = true;
                }
                default -> throw new IllegalArgumentException("window text does not fit");
            }
        }
        if (cols!=0) result.append(panel.space(144-cursor));
        else if (headingWidth>256) throw new IllegalArgumentException("title does not fit");
        return result.build();
    }
}
