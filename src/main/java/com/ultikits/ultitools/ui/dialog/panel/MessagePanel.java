package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.ui.dialog.*;
import com.ultikits.ultitools.ui.dialog.layout.LayoutFonts;
import com.ultikits.ultitools.ui.dialog.layout.LayoutRenderer;
import com.ultikits.ultitools.ui.dialog.layout.LayoutSprites;
import com.ultikits.ultitools.ui.layout.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.jetbrains.annotations.Nullable;

/** Passive component pages with the original native answer and exit targets. */
final class MessagePanel {
    // At 240px, reserve the header and footer, 8px padding, a 10px gap and two 20px button rows.
    // Up to 8px of additional vertical alignment can be needed for an icon.
    private static final int LINES = 8;
    // The client rejects frames from 2 MiB after compression. The plate has its own budget.
    private static final int PAGE_BYTES = 1024 * 1024;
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

    private List<Row> rows() {
        var rows = new ArrayList<Row>();
        boolean danger = model.buttons().stream().anyMatch(b -> b.role() instanceof ButtonRole.Yes && b.tone()==Tone.DANGER);
        if (model.status()!=null) add(rows,model.status(),danger ? "danger-status" : "status");
        if (model.summary()!=null) add(rows,model.summary(),"secondary");
        for (var line : model.body()) add(rows,line,"text");

        return rows;
    }

    /** Empty if the native lines of any page are too large. No button callback has run by then. */
    List<PanelLayout.MessagePage> pages() {
        var rows = rows();
        if (oversized(rows)) return List.of();
        boolean paged = rows.size()>LINES;
        // Navigation needs a multi-action dialog. Keep No as the only Escape target and
        // render it as answer 1, so a custom Leave renderer cannot change its label.
        boolean noAsExit = paged && model.kind()==DialogModel.Kind.CONFIRMATION
                && model.buttons().getLast().role() instanceof ButtonRole.No;
        var main = noAsExit ? List.of(model.buttons().getFirst()) : model.buttons();
        int columns = paged && main.size()==1 ? 3 : main.size();
        var buttons = new ArrayList<PanelLayout.Action>();
        for (var button : main) buttons.add(action(button,buttons.size(),columns));
        var exit = footerAction(noAsExit);
        var answers = List.copyOf(buttons);
        var render = PanelDelivery.scopedPages(start -> {
            var body = page(rows.subList(start,Math.min(start+LINES,rows.size())),paged,answers,exit,columns);
            if (!paged) return new PanelLayout.MessagePage(body,Component.empty(),Component.empty());
            String count = (start/LINES+1) + "/" + Math.ceilDiv(rows.size(),LINES);
            return new PanelLayout.MessagePage(body,turn("< " + count,columns),turn(count + " >",columns));
        });
        // Freeze the callbacks and line breaks above. Only encode the visible slice, even for a book.
        return new AbstractList<>() {
            private PanelLayout.MessagePage current;
            private int visible = -1;

            @Override public int size() { return Math.max(1,Math.ceilDiv(rows.size(),LINES)); }

            @Override public PanelLayout.MessagePage get(int index) {
                int start = Objects.checkIndex(index,size()) * LINES;
                if (index != visible) {
                    current = render.apply(start);
                    visible = index;
                }
                return current;
            }
        };
    }

    private static boolean oversized(List<Row> rows) {
        long size = 0;
        for (int i=0; i<rows.size(); i++) {
            if (i%LINES == 0) size = 0;
            var line = rows.get(i).original();
            if (line != null) size += GsonComponentSerializer.gson().serialize(line).getBytes(StandardCharsets.UTF_8).length;
            if (size > PAGE_BYTES) return true;
        }
        return false;
    }

    private @Nullable PanelLayout.Action footerAction(boolean noAsExit) {
        var footer = noAsExit ? model.buttons().getLast() : model.exit();
        return footer==null ? null : action(footer,noAsExit ? 1 : -1,1);
    }

    private Component turn(String text, int columns) {
        var label = Component.text(text);
        try {
            var navigation = new WindowParts(panel,model,parts.scope(),true,true);
            var button = new DialogModel.Button(label,null,new ButtonRole.Ack());
            var face = navigation.button(button,0,columns,label,null);
            if (navigation.clipped().isEmpty()) return face.shadowColor(ShadowColor.none());
        } catch (RuntimeException | LinkageError invalid) {
            PanelDelivery.nativePart("page button");
        }
        return label;
    }

    private void add(List<Row> rows, Component line, String key) {
        try {
            var node = Node.<Void>text(Text.literal(line)).color(color(key));
            var drawing = Drawing.record(node,parts.scope(),Integer.MAX_VALUE);
            for (var command : drawing.commands()) rows.add(new Row(((DrawCommand.Line)command).runs(),null));
        } catch (RuntimeException | LinkageError invalid) {
            PanelDelivery.nativePart("body text");
            var glyphs = new ArrayList<PanelText.Glyph>();
            nativeRows(line,Style.style(TextColor.color(color(key))),rows,glyphs);
            flush(rows,glyphs);
        }
    }

    private void nativeRows(Component value, Style parent, List<Row> rows, List<PanelText.Glyph> glyphs) {
        var style = value.style().merge(parent,Style.Merge.Strategy.IF_ABSENT_ON_TARGET);
        if (value instanceof TextComponent text) {
            PanelText.nativeText(text.content(),style,glyphs);
        } else {
            flush(rows,glyphs);
            // Only the client knows the translation or key binding. Reserve two adjacent rows
            // and measure its literal children separately, even when they form a long paragraph.
            if (rows.size()%LINES == LINES-1) rows.add(new Row(List.of(),null));
            rows.add(new Row(List.of(),value.children(List.of()).style(style).shadowColor(ShadowColor.none())));
            rows.add(new Row(List.of(),null));
        }
        for (var child : value.children()) nativeRows(child,style,rows,glyphs);
    }

    private void flush(List<Row> rows, List<PanelText.Glyph> glyphs) {
        if (glyphs.isEmpty()) return;
        for (var line : new PanelText(glyphs).wrap(288)) {
            var text = line.glyphs().isEmpty() ? null : line.render().compact().shadowColor(ShadowColor.none());
            rows.add(new Row(List.of(),text));
        }
        glyphs.clear();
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

    private Component fallback(DialogModel.Button button, String part) {
        parts.clipped();
        PanelDelivery.nativePart(part);
        return PaperDialogPresenter.label(button.label(),button.detail());
    }

    private PanelLayout.Action action(DialogModel.Button button, int index, int columns) {
        int width = PanelPack.buttonWidth(columns);
        Component label;
        var hints = new ArrayList<Component>();
        try {
            label = parts.button(button,index,columns,button.label(),button.detail());
            hints.addAll(parts.clipped());
        } catch (PageParts.CallbackFailure callback) {
            label = fallback(button,callback.part());
        } catch (RuntimeException | LinkageError invalid) {
            label = fallback(button,"button or detail text");
        }
        if (button.tooltip()!=null) hints.add(button.tooltip());
        var tooltip = hints.isEmpty() ? null : Component.join(JoinConfiguration.newlines(),hints).shadowColor(ShadowColor.none());
        return new PanelLayout.Action(label.shadowColor(ShadowColor.none()),tooltip,button.role(),width);
    }
}
