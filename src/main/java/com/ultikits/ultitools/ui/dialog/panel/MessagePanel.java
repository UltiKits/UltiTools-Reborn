package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.ui.dialog.*;
import com.ultikits.ultitools.ui.dialog.layout.LayoutFonts;
import com.ultikits.ultitools.ui.dialog.layout.LayoutRenderer;
import com.ultikits.ultitools.ui.dialog.layout.LayoutSprites;
import com.ultikits.ultitools.ui.layout.*;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;
import org.jetbrains.annotations.Nullable;

/** Passive component pages with the original native answer and exit targets. */
final class MessagePanel {
    // At 240px, reserve the header and footer, 8px padding, a 10px gap and two 20px button rows.
    // Up to 8px of additional vertical alignment can be needed for an icon.
    private static final int LINES = 8;
    private static final int TITLE = 18;
    private static final int STEP = 9;

    private final PanelLayout panel;
    private final DialogModel model;
    private final WindowParts parts;
    private final LayoutRenderer renderer = new LayoutRenderer(LayoutFonts.INSTANCE, LayoutSprites.INSTANCE);
    private final Layout<Void> plate;
    private final List<DrawCommand> heading;
    private final Component title;

    private record Row(List<DrawCommand.Run> runs, @Nullable Component original) {}

    MessagePanel(PanelLayout panel, DialogModel model, @Nullable BuildScope viewer) {
        this.panel = panel;
        this.model = model;
        parts = new WindowParts(panel,model,viewer,false,true);
        // Freeze the plate once. The message has its own native buttons and title slot.
        var style = parts.plate();
        var palette = Theme.builder().background(color("panel")).border(color("border")).build();
        plate = Layout.<Void>builder(Text.literal(model.title())).theme(palette).noTitle()
                .style(LayoutPart.PLATE,(base,state) -> style.toBuilder()).root(Node.space(1,1)).build();
        heading = heading();
        title = heading.isEmpty() ? model.title().shadowColor(ShadowColor.none()) : Component.empty();
    }

    private int color(String key) { return panel.theme().colors().get(key).value(); }

    private List<DrawCommand> heading() {
        try {
            var drawing = parts.heading(model.icon());
            if (!drawing.actions().isEmpty()) throw new IllegalArgumentException("Interactive TITLE");
            return drawing.commands();
        } catch (RuntimeException | LinkageError invalid) {
            PanelDelivery.nativePart("TITLE");
            return List.of();
        }
    }

    List<PanelLayout.Page> pages() {
        var rows = new ArrayList<Row>();
        boolean danger = model.buttons().stream().anyMatch(b -> b.role() instanceof ButtonRole.Yes && b.tone()==Tone.DANGER);
        if (model.status()!=null) add(rows,model.status(),danger ? "danger-status" : "status");
        if (model.summary()!=null) add(rows,model.summary(),"secondary");
        for (var line : model.body()) add(rows,line,"text");

        boolean paged = rows.size()>LINES;
        int columns = paged && model.buttons().size()==1 ? 3 : model.buttons().size();
        var buttons = new ArrayList<PanelLayout.Action>();
        for (var button : model.buttons()) buttons.add(action(button,buttons.size(),columns));
        var exit = model.exit()==null ? null : action(model.exit(),-1,1);
        var answers = List.copyOf(buttons);
        // Freeze the callbacks and line breaks above. Only encode the visible slice, even for a book.
        return new AbstractList<>() {
            private PanelLayout.Page current;
            private int visible = -1;

            @Override public int size() { return Math.max(1,Math.ceilDiv(rows.size(),LINES)); }

            @Override public PanelLayout.Page get(int index) {
                int start = Objects.checkIndex(index,size()) * LINES;
                if (index != visible) {
                    var slice = rows.subList(start,Math.min(start+LINES,rows.size()));
                    current = page(slice,paged,answers,exit,columns);
                    visible = index;
                }
                return current;
            }
        };
    }

    private void add(List<Row> rows, Component line, String key) {
        try {
            var node = Node.<Void>text(Text.literal(line)).color(color(key));
            var drawing = Drawing.record(node,parts.scope(),Integer.MAX_VALUE);
            for (var command : drawing.commands()) rows.add(new Row(((DrawCommand.Line)command).runs(),null));
        } catch (RuntimeException | LinkageError invalid) {
            PanelDelivery.nativePart("body text");
            rows.add(new Row(List.of(),line.colorIfAbsent(TextColor.color(color(key))).shadowColor(ShadowColor.none())));
        }
    }

    private PanelLayout.Page page(List<Row> slice, boolean paged, List<PanelLayout.Action> answers,
                                  @Nullable PanelLayout.Action exit, int columns) {
        Component caption = title;
        Component content;
        try {
            content = body(slice,paged,heading);
        } catch (RuntimeException | LinkageError invalid) {
            // A custom sprite can pass measurement and fail only when the font offset is chosen.
            if (heading.isEmpty()) throw invalid;
            PanelDelivery.nativePart("TITLE");
            caption = model.title().shadowColor(ShadowColor.none());
            content = body(slice,paged,List.of());
        }
        return new PanelLayout.Page(caption,content,300,answers,exit,columns,model.escapeCloses(),
                model.kind()==DialogModel.Kind.NOTICE);
    }

    private Component body(List<Row> slice, boolean paged, List<DrawCommand> header) {
        var commands = new ArrayList<>(header);
        var nativeLines = new HashMap<Integer,Component>();
        int y = TITLE;
        for (var row : slice) {
            if (row.original()!=null) nativeLines.put(y/STEP,row.original());
            else commands.add(new DrawCommand.Line(row.runs(),0,y,FontSize.BODY));
            y += STEP;
        }
        // Keep the targets in the same places on the shorter last page.
        int height = paged ? TITLE+LINES*STEP : y;
        var drawing = new Drawing<Void>(commands,List.of(),height);
        return renderer.message(plate,drawing,parts.scope(),nativeLines);
    }

    private PanelLayout.Action action(DialogModel.Button button, int index, int columns) {
        int width = PanelPack.buttonWidth(columns);
        Component label;
        var hints = new ArrayList<Component>();
        try {
            label = parts.button(button,index,columns,button.label(),button.detail());
            hints.addAll(parts.clipped());
        } catch (RuntimeException | LinkageError invalid) {
            parts.clipped();
            PanelDelivery.nativePart(invalid instanceof PageParts.CallbackFailure callback
                    ? callback.part() : "button or detail text");
            label = PaperDialogPresenter.label(button.label(),button.detail());
        }
        if (button.tooltip()!=null) hints.add(button.tooltip());
        var tooltip = hints.isEmpty() ? null : Component.join(JoinConfiguration.newlines(),hints).shadowColor(ShadowColor.none());
        return new PanelLayout.Action(label.shadowColor(ShadowColor.none()),tooltip,button.role(),width);
    }
}
