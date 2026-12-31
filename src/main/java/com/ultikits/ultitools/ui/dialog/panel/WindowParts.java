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
    private final LayoutRenderer renderer = new LayoutRenderer(LayoutFonts.INSTANCE,LayoutSprites.INSTANCE);
    private final PanelLayout panel;
    private final LayoutPart.State page;
    private final BuildScope scope;
    private final Style plate;
    private final boolean smoothPlate;
    private final boolean message;

    private int headingWidth;

    WindowParts(PanelLayout panel, DialogModel model, BuildScope viewer, boolean form) {
        this(panel,model,viewer,form,false);
    }

    WindowParts(PanelLayout panel, DialogModel model, BuildScope viewer, boolean paletteOnly, boolean message) {
        this.message = message;
        this.panel = panel;
        // Compact windows keep native row metrics. Messages use the full component measure.
        smoothPlate = viewer != null && viewer.measure() instanceof TextMeasure.Curves;
        page = new LayoutPart.State(Text.literal(model.title()));
        // Never retry failed form callbacks or expose internal navigation to application callbacks.
        Theme theme = paletteOnly || model.theme() == null ? panel.theme().formTheme() : model.theme();
        scope = buildScope(theme,viewer);
        plate = message ? messagePlate(theme) : PageParts.plate(PAGE.style(theme,LayoutPart.PLATE,page,
                Style.builder().fill(color("panel")).border(color("border"))));
    }

    private BuildScope buildScope(Theme theme, BuildScope viewer) {
        var callbacks = message ? PageParts.simpleFormTheme(theme) : theme;
        return BuildScope.of(callbacks,288,viewer == null ? Locale.ROOT : viewer.locale(),
                message && smoothPlate ? LayoutFonts.CURVES : LayoutFonts.INSTANCE,text -> resolve(text,viewer));
    }

    private Component resolve(Text text, BuildScope viewer) {
        if (viewer == null && !(text instanceof Text.Literal))
            throw new IllegalArgumentException("missing message resolver");
        var value = text instanceof Text.Literal literal ? literal.component() : viewer.resolve().apply(text);
        try {
            if (message) PanelText.checkComponent(value,0);
            else PanelPresenter.checkLabel(value);
        } catch (PanelText.Unmeasurable ex) {
            throw new IllegalArgumentException("unsupported window text",ex);
        }
        return value;
    }

    private Style messagePlate(Theme theme) {
        var defaults = Style.builder().fill(color("panel")).border(color("border")).radius(7).build();
        try {
            return PageParts.plate(PAGE.style(theme,LayoutPart.PLATE,page,defaults.toBuilder()));
        } catch (RuntimeException | LinkageError invalid) {
            PanelDelivery.nativePart("PLATE");
            return defaults;
        }
    }

    BuildScope scope() { return scope; }
    Style plate() { return plate; }

    Drawing<Void> heading(UiIcon icon) {
        var local = scope.withSize(288,10);
        var style = PAGE.style(scope.theme(),LayoutPart.TITLE,page);
        PageParts.slot(LayoutPart.TITLE,style,288,10);
        var text = Node.<Void>text(page.title()).size(style.fontSize()==null ? FontSize.TITLE : style.fontSize())
                .color(style.textColor()).bold(style.bold()==null || style.bold()).overflow(Node.Overflow.ELLIPSIS);
        var content = icon == null ? text : Node.row(4,Node.icon(icon,8),Node.fill(text));
        var node = PAGE.node(local,LayoutPart.TITLE,page,style,content);
        if ((node.equals(content) || node instanceof Node.Box<Void> box && box.child() == content)
                && local.width(page.title(),text.size(),text.bold()) > (icon == null ? 288 : 276))
            throw new IllegalArgumentException("title does not fit");
        return Drawing.record(node,local,10);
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
        var styled = Node.box(style,content);
        var rendered = PAGE.node(local,LayoutPart.TITLE,page,Style.builder().build(),styled);
        boolean flat = styled.equals(rendered)
                && style.equals(Style.builder().bold(style.bold()).textColor(style.textColor()).textAlign(CENTER).build());
        var aligned = Node.align(titleAlignment(rendered),CENTER,rendered);
        var heading = slot(aligned,256,false,flat ? commands -> flatRow(commands,0) : null);
        // The native title is centered together with a 10px gap and a 20px warning button.
        int half = flat ? (headingWidth+1)/2 : 128;
        int offset = half + 15 - PanelPack.WIDTH/2 + 1;
        var result = Component.text().append(panel.space(offset));
        appendPlate(result);
        result.append(panel.space(-offset));
        if (!flat) result.append(panel.space(half));
        return result.append(heading).append(panel.space(flat ? headingWidth%2 : half)).build();
    }

    // Align the finished title in its slot so a wrapper measures only the content it paints.
    private static Node.Alignment titleAlignment(Node<Void> rendered) {
        var node = rendered;
        while (node instanceof Node.Box<Void> box) {
            if (box.style().textAlign()!=null) return box.style().textAlign();
            node = box.child();
        }
        return CENTER;
    }

    private void appendPlate(TextComponent.Builder result) {
        if (plate.fill()!=null) result.append(panel.decoration("sheet","panel").color(TextColor.color(plate.fill())));
        if (plate.border()!=null && plate.borderWidth()>0)
            result.append(panel.decoration("frame","border").color(TextColor.color(plate.border())));
        if (!plate.equals(Style.builder().fill(plate.fill()).border(plate.border()).build()))
            result.append(panel.space(162),renderer.windowPlate(plate,scope.theme(),smoothPlate),panel.space(-162));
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
        if (message) base.radius(3).border(color("border"));
        var frame = BUTTON.style(scope.theme(),ButtonPart.BODY,state,base);
        if (leave) frame = PAGE.style(scope.theme(),LayoutPart.LEAVE,page,frame.toBuilder());
        var type = BUTTON.style(scope.theme(),ButtonPart.LABEL,state);
        var text = BUTTON.node(local,ButtonPart.LABEL,state,type,Node.text(Text.literal(label)));
        var row = buttonRow(button,text,detail,frame);
        var box = Node.box(frame,row);
        var face = leave ? PAGE.button(local,LayoutPart.LEAVE,page,state,box)
                : BUTTON.node(local,ButtonPart.BODY,state,frame,row);
        boolean replaced = !box.equals(face);
        if (message) return renderer.messageButton(face,scope,width,replaced);
        boolean flat = !replaced && flatButton(frame,text,width);
        var value = slot(face,width,leave && replaced,flat ? commands -> flatRow(commands,cols) : null);
        return leave ? footer(value) : value;
    }

    List<Component> clipped() { return renderer.takeClippedLabels(); }

    private Node<Void> buttonRow(DialogModel.Button button, Node<Void> text, Component detail, Style frame) {
        var content = withIcon(button.icon(),text);
        if (detail!=null) content = Node.row(8,Node.fill(content),Node.<Void>text(Text.literal(detail)).color(color("detail")));
        var stripe = Node.<Void>box(Style.builder().fill(color(button.tone().name().toLowerCase(Locale.ROOT))).build(),
                Node.space(2,Math.max(1,Math.min(18,(frame.height()==0 ? 20 : frame.height())-frame.paddingTop()-frame.paddingBottom()))));
        return Node.align(START,CENTER,Node.row(5,stripe,Node.fill(content)));
    }

    private Component footer(Component value) {
        if (plate.border()==null || plate.borderWidth()==0) return value;
        // A child of the decoration would inherit its bitmap-only font.
        var edge = panel.decoration("footer","border").color(TextColor.color(plate.border()));
        return Component.empty().append(edge).append(value);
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

    private Component slot(Node<Void> node, int width, boolean outside, Function<List<DrawCommand>,Component> compact) {
        var result = renderer.window(node,compact == null ? scope : nativeScope(),width,outside,compact);
        if (!renderer.takeClippedLabels().isEmpty()) throw new IllegalArgumentException("window part does not fit");
        return result;
    }

    /** Encode measured commands with the native font and the pack's fixed-size button tiles. */
    private Component flatRow(List<DrawCommand> commands, int cols) {
        var result = Component.text();
        int cursor = 144;
        boolean label = false;
        for (var command : commands) {
            if (command instanceof DrawCommand.Box box) {
                cursor = flatBox(result,box,cursor,cols);
            } else if (command instanceof DrawCommand.Icon icon) {
                if (cols!=0) result.append(panel.space(icon.x()-cursor));
                else headingWidth += 12;
                result.append(panel.icon(icon.icon()));
                cursor = icon.x()+12;
            } else if (command instanceof DrawCommand.Line line) {
                if (label && cols==0) throw new IllegalArgumentException("multiline window title");
                if (label) {
                    result.append(Component.text("  "));
                    cursor += 8;
                }
                var run = line(line.runs());
                if (cols!=0) result.append(panel.space(line.x()-cursor));
                else headingWidth += run.width();
                result.append(panel.render(run));
                cursor = line.x()+run.width();
                label = true;
            } else throw new IllegalArgumentException("window text does not fit");
        }
        if (cols!=0) result.append(panel.space(144-cursor));
        else if (headingWidth>256) throw new IllegalArgumentException("title does not fit");
        return result.build();
    }

    private int flatBox(TextComponent.Builder result, DrawCommand.Box box, int cursor, int cols) {
        if (box.fill()==null) return cursor;
        var base = TextColor.color(box.fill());
        if (box.rect().width()==2) {
            result.append(panel.space(box.rect().x()-cursor),panel.decoration("stripe","default").color(base));
            return box.rect().x()+2;
        }
        var shine = TextColor.color(Math.min(255,base.red()+16),Math.min(255,base.green()+16),
                Math.min(255,base.blue()+16));
        int left = box.rect().x()+3;
        result.append(panel.space(left-144),panel.decoration("shine"+cols,"button").color(shine),
                panel.decoration("face"+cols,"button").color(base));
        return left;
    }
}
