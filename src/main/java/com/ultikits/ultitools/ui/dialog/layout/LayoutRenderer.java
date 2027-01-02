package com.ultikits.ultitools.ui.dialog.layout;

import com.ultikits.ultitools.compat.SpriteText;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.TextInput;
import com.ultikits.ultitools.ui.SliderInput;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.UiIcon;
import com.ultikits.ultitools.ui.dialog.ButtonRole;
import com.ultikits.ultitools.ui.dialog.panel.PanelLayout;
import com.ultikits.ultitools.ui.dialog.panel.ImageFrame;
import com.ultikits.ultitools.ui.layout.*;
import com.ultikits.ultitools.ui.layout.DrawCommand.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.event.*;
import net.kyori.adventure.text.format.*;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.jetbrains.annotations.ApiStatus;

import static com.ultikits.ultitools.ui.dialog.layout.LayoutRow.glyph;

/** Compiles one dialog completely before publishing any actions. */
@ApiStatus.Internal
public final class LayoutRenderer {
    /** Half of the plate. It reaches past the scroll bar, 160px from the center. */
    private static final int SHEET = 162;
    /** From the top of a caption to its text field. */
    private static final int CAPTION = 13;

    private final LayoutFonts fonts;
    private final LayoutSprites sprites;
    private final ImageFrame images;
    private LayoutRow[] rows;
    private int shift;
    private final boolean animations;
    private boolean control;
    private boolean smoothPlate;
    private long windowBytes;
    private int controlCenter = 10;
    private com.ultikits.ultitools.ui.layout.Style actionPlate;
    private int extraRows;
    private boolean sheet;

    private final Set<Component> clipped = new LinkedHashSet<>();

    boolean smoothPlate() { return smoothPlate; }

    /** Simple forms have no interactive header. Its passive hits carry the original shortened text. */
    public void collectClippedLabels(Drawing<?> drawing, BuildScope scope) {
        for (var command : drawing.commands())
            if (command instanceof Hit hit && hit.hint() != null) clipped.add(scope.resolve().apply(hit.hint()));
    }

    public List<Component> takeClippedLabels() {
        var result = List.copyOf(clipped);
        clipped.clear();
        return result;
    }

    public <A> Component option(Node<A> node, BuildScope scope, FormPart part) {
        return face(node,scope,278,20,part);
    }

    private <A> Component face(Node<A> node, BuildScope scope, int width, int height, Enum<?> part) {
        try {
            return control(node,scope,null,width,height,part == LayoutPart.LEAVE);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(part+": "+ex.getMessage(),ex);
        }
    }

    /** Collapse the visual subtree onto the native option label, keeping its advance zero. */
    public <A> Component control(Node<A> node, BuildScope scope) {
        return control(node, scope, null);
    }

    public <A> Component control(Node<A> node, BuildScope scope, List<A> actions) {
        if (actions == null) return control(node, scope, null, 278, 20, false);
        var face = control(Node.align(Node.Alignment.START, Node.Alignment.CENTER, node), scope, actions, 278, 15, true);
        if (sheet) {
            var below = new LayoutRow(sprites,0,false);
            coverButtonEdge(below,139,scope.theme());
            return Component.text().append(face).append(below.finish()).build();
        }
        if (actionPlate == null) return face;
        // The grid has 20px buttons with a 2px gap. Anchor each slice to its own label
        // so a long list never exceeds the font's vertical range.
        int remaining = --extraRows;
        var row = new LayoutRow(sprites,0,false);
        int height = 42+22*remaining;
        new PlatePaint(this,actionPlate,scope.theme(),height,20,37,28,row).paint();
        row.put(0,face,0);
        new PlatePaint(this,actionPlate,scope.theme(),height,37,remaining == 0 ? 46 : 42,28,row).paint();
        return row.finish();
    }

    private <A> Component control(Node<A> node, BuildScope scope, List<A> actions, int width, int height, boolean outside) {
        return control(node,scope,actions,width,height,outside,null);
    }

    /** The native title anchors the plate independently of the scroll position. */
    public Component windowPlate(com.ultikits.ultitools.ui.layout.Style style, Theme theme, boolean smooth) {
        smoothPlate = smooth;
        var row = new LayoutRow(sprites,0,false);
        new PlatePaint(this,style,theme,18,-4,22,5,row).paint();
        return row.finish();
    }

    /** A native window can encode a whole flat row with a few pre-baked glyphs. */
    public Component window(Node<Void> node, BuildScope scope, int width,
                            java.util.function.Function<List<DrawCommand>,Component> compact) {
        return window(node,scope,width,false,compact);
    }

    /** Replaced exit faces need the same native backing as a page exit. */
    public Component window(Node<Void> node, BuildScope scope, int width, boolean outside,
                            java.util.function.Function<List<DrawCommand>,Component> compact) {
        var value = control(node,scope,null,width,20,outside,compact);
        return compact == null ? checkedWindow(value) : value;
    }

    /** @since 7.16.0 */
    @ApiStatus.Internal @ApiStatus.Experimental
    public Component messageButton(Node<Void> node, BuildScope scope, int width, boolean outside) {
        return checkedWindow(control(node,scope,null,width,20,outside,commands ->
                paintControl(commands.stream().map(c -> messageFace(c,width)).toList(),scope,20,true)));
    }

    private Component checkedWindow(Component value) {
        if ((windowBytes += bytes(value)) > 262144) throw new Failure("size","Window controls exceed 256 KiB");
        return value;
    }

    private <A> Component control(Node<A> node, BuildScope scope, List<A> actions, int width, int height,
                                  boolean outside, java.util.function.Function<List<DrawCommand>,Component> compact) {
        var style = com.ultikits.ultitools.ui.layout.Style.builder().width(width).height(height);
        if (outside) style.fill(scope.theme().surface()).border(scope.theme().border());
        var slot = Node.<A>stack(288,height,List.of(Node.at((288-width)/2,0,
                Node.box(style.build(),node))));
        var drawing = Drawing.record(slot,scope,height);
        if (compact != null) return compact.apply(drawing.commands());
        if (actions != null) {
            if (drawing.actions().size() > 1) throw new Failure("control", "Expected at most one action per form button");
            actions.addAll(drawing.actions());
        }
        return paintControl(drawing.commands(),scope,height,actions == null);
    }

    private Component paintControl(List<DrawCommand> commands, BuildScope scope, int height, boolean passive) {
        var local = new LayoutRenderer(fonts,sprites,animations,images);
        local.control = true;
        if (height == 10) local.controlCenter = 5;
        var row = new LayoutRow(sprites,0,false);
        local.rows = new LayoutRow[]{row,row,row};
        var paint = new LayoutPaint(local.rows,sprites,0,true);
        for (int i=0; i<commands.size(); i++) {
            if (passive && commands.get(i) instanceof Hit hit) {
                if (hit.actionId()!=null || hit.hint()==null) throw new Failure("control","Nested targets in a native option");
                clipped.add(scope.resolve().apply(hit.hint()));
                continue;
            }
            i += local.layer(paint,commands.get(i),commands.subList(i+1,commands.size()),scope,new StringJoiner(", "));
        }
        paint.flush();
        return row.finish();
    }

    // Reserve the focus rim after measurement so full-slot replacements keep their original dimensions.
    private static DrawCommand messageFace(DrawCommand command, int width) {
        if (!(command instanceof Box box)) return command;
        var rect = box.rect();
        int left = (288-width)/2+1;
        int right = left+width-2;
        int x = Math.max(left,rect.x());
        int y = Math.max(1,rect.y());
        int endX = Math.min(right,rect.x()+rect.width());
        int endY = Math.min(19,rect.y()+rect.height());
        var face = new Rect(x,y,Math.max(0,endX-x),Math.max(0,endY-y));
        return new Box(face,box.fill(),box.gradientEnd(),box.horizontalGradient(),box.border(),box.borderWidth(),
                box.topLeftRadius(),box.topRightRadius(),box.bottomRightRadius(),box.bottomLeftRadius(),
                box.shadow(),box.shadowColor(),Math.clamp(box.shadowOffsetX(),left-x,right-endX),
                Math.clamp(box.shadowOffsetY(),1-y,19-endY));
    }

    public LayoutRenderer(LayoutFonts fonts, LayoutSprites sprites, boolean animations) {
        this(fonts, sprites, animations, null);
    }

    public LayoutRenderer(LayoutFonts fonts, LayoutSprites sprites, ImageFrame images) {
        this(fonts, sprites, true, images);
    }

    public LayoutRenderer(LayoutFonts fonts, LayoutSprites sprites, boolean animations, ImageFrame images) {
        this.images = images;
        this.fonts = fonts;
        this.sprites = sprites;
        this.animations = animations;
    }

    public LayoutRenderer(LayoutFonts fonts, LayoutSprites sprites) { this(fonts,sprites,true); }

    @ApiStatus.Internal
    public static final class Failure extends IllegalStateException {
        private static final long serialVersionUID = 1L;
        private final String kind;
        Failure(String kind, String message) {
            super(message);
            this.kind = kind;
        }
        public String kind() { return kind; }
    }

    /** Component totals only. The native fallback can log these without exposing field contents. */
    @ApiStatus.Internal
    public static final class FormSize extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;
        public static final int LIMIT = 512 * 1024;

        public FormSize(long actual, String breakdown) {
            super("Form size " + actual + " bytes, limit " + LIMIT + " bytes. " + breakdown);
        }
    }

    /** The title draws a plate over the full height of the window, outside the scroll area. Each field draws its own background. */
    public LayoutRenderer onSheet() {
        sheet = true;
        return this;
    }

    public boolean sheet() { return sheet; }

    public PanelLayout.Page compile(Layout<?> layout, Drawing<?> drawing, LayoutHits hits, BuildScope scope,
                                    Component leave, Consumer<String> warn) {
        boolean form = layout.root() instanceof FormPage<?>;
        int titleEnd = sheet ? ((FormPage<?>)layout.root()).titleHeight() : 0;
        var heading = drawing.commands().stream().filter(c -> sheet && top(c) < titleEnd).toList();
        var content = heading.isEmpty() ? drawing : new Drawing<>(drawing.commands().stream().filter(c -> top(c) >= titleEnd).toList(),
                drawing.actions(),drawing.height());
        var message = paintBody(layout,content,hits,scope,warn,Map.of());
        var title = sheet ? sheetTitle(layout,heading,scope) : title(layout,scope);
        Component exitLabel = exit(layout,scope,leave);
        // Repeated hover text can be much larger than the packet budget. Never expand it as one string.
        checkSize(title, message, exitLabel, rows.length, form, warn);
        var tooltip = clipped.isEmpty() ? null : Component.join(JoinConfiguration.newlines(),clipped);
        var action = new PanelLayout.Action(exitLabel,tooltip,new ButtonRole.Cancel(),108);
        if (form) {
            var root = (FormPage<?>)layout.root();
            var label = submit(root,scope,layout,drawing.height());
            var button = new PanelLayout.Action(label,null,new ButtonRole.Submit(),108);
            return new PanelLayout.Page(title,message,300,List.of(button),action,1,true,false);
        }
        return new PanelLayout.Page(title,message,300,List.of(action),null,1,true,true);
    }

    /** A message uses the same plate and glyphs as a component page, with native actions below.
     * @since 7.16.0 */
    @ApiStatus.Internal
    @ApiStatus.Experimental
    public Component message(Layout<?> layout, Drawing<?> drawing, BuildScope scope, Map<Integer,Component> nativeLines) {
        var hits = LayoutHits.of(drawing,2,null);
        var result = paintBody(layout,drawing,hits,scope,ignored -> {},nativeLines);
        checkSize(Component.empty(),result,Component.empty(),rows.length,false,ignored -> {});
        return result;
    }

    private Component paintBody(Layout<?> layout, Drawing<?> drawing, LayoutHits hits, BuildScope scope,
                                Consumer<String> warn, Map<Integer,Component> nativeLines) {
        clipped.clear();
        smoothPlate = scope.measure() instanceof TextMeasure.Curves;
        actionPlate = null;
        shift = hits.shift();
        boolean form = layout.root() instanceof FormPage<?>;
        int count = rowCount(form, drawing, hits);
        rows = new LayoutRow[count];
        paintBackground(layout, hits, scope, count, drawing.height());
        if (form && !sheet) {
            formBacking(layout, drawing);
        }
        paintCommands(drawing, scope, warn, form);
        var body = Component.text();
        for (int i=0; i<count; i++) {
            if (i>0) body.appendNewline();
            var encoded = rows[i].finish();
            // The client centers an unmeasurable paragraph on its own reserved row.
            body.append(nativeLines.getOrDefault(i-(shift+4)/9,encoded));
        }
        LayoutRow.verify(rows);
        return body.build();
    }

    private <A> Component exit(Layout<A> layout, BuildScope scope, Component label) {
        var parts = layout.parts();
        if (!parts.custom(scope.theme(),LayoutPart.LEAVE)) return leave(label,scope);
        var text = Text.literal(label);
        var style = parts.style(scope.theme(),LayoutPart.LEAVE,layout.partState(),text);
        var face = parts.button(scope.withSize(108,20),LayoutPart.LEAVE,layout.partState(),style,
                Node.<A>text(text).overflow(Node.Overflow.ELLIPSIS),text);
        return face == null ? leave(label,scope) : face(face,scope,108,20,LayoutPart.LEAVE);
    }

    /** A native caption has its anchor at the left edge of the slot. */
    public Component caption(Node<?> node, BuildScope scope, int width) {
        var centered = Node.align(Node.Alignment.STRETCH,Node.Alignment.CENTER,node);
        return ControlSkin.move(width/2).append(face(centered,scope,width,10,FormPart.LABEL))
                .append(ControlSkin.move(-width/2));
    }

    private int rowCount(boolean form, Drawing<?> drawing, LayoutHits hits) {
        int count = hits.rows();
        // Native fields follow the message with a 10px gap. Only the plate spans the input rows.
        if (form) {
            if (shift != 0) throw new Failure("control","Form header requires vertical shift");
            var first = drawing.commands().stream().filter(NativeControl.class::isInstance)
                    .map(NativeControl.class::cast).findFirst().orElseThrow();
            count = (first.rect().y() - 10) / 9;
        }
        if (count > 18 && shift>=9) throw new Failure("top",
                "A short top target cannot extend to 8 pixels without overlapping another region.");
        if (count > 18) throw new Failure("rows","Layout exceeds 18 rows");
        return count;
    }

    private void paintBackground(Layout<?> layout, LayoutHits hits, BuildScope scope, int count, int height) {
        // A centered narrow line can reach the focus outline. Keep a full-width line for reflow.
        // The last focus pixel at height 18 is beyond the first row's maximum offset (161).
        int bottomRow = (!layout.contentFill() || styled(layout)) && count == 18 ? 1 : 0;
        Arrays.setAll(rows, i -> new LayoutRow(sprites,i <= bottomRow ? 136 : 146,false));
        hits.regions().forEach((hit, area) -> {
            var style = Style.style();
            if (hit.actionId() != null) style.clickEvent(ClickEvent.custom(LayoutHits.KEY,
                    LayoutHits.payload(hits.tokens().get(hit.actionId()))));
            if (hit.hint() != null) style.hoverEvent(HoverEvent.showText(hint(scope.resolve().apply(hit.hint()))));
            var event = style.build();
            for (var r : area) clicks(r.x(),r.y()+shift,r.width(),r.height(),event);
        });
        if (sheet) return;
        if (!layout.contentFill()) coverFocusOutline(bottomRow,layout.controlTheme().background());
        else if (styled(layout) || height > Layout.contentHeight()) {
            var style = layout.parts().style(layout.theme(),LayoutPart.PLATE,layout.partState());
            boolean form = layout.root() instanceof FormPage<?>;
            int total = form ? height+38+22*((FormPage<?>)layout.root()).controls().size() : count*9+8;
            int stop = form ? height+18 : total+4;
            int split = form ? stop : Math.min(165,stop);
            new PlatePaint(this,style,layout.theme(),total,-4,split,4,rows[0]).paint();
            if (stop > split)
                new PlatePaint(this,style,layout.theme(),total,split,stop,13,rows[1]).paint();
        } else plate(rows[0],layout,hits.rows());
    }

    private void formBacking(Layout<?> layout, Drawing<?> drawing) {
        // Replace the rounded rim with straight sides through the 10px gap before Submit.
        // The plate can overhang the last field by 0..8px. A 16px strip covers every rim.
        int dy = drawing.height()+8+10-16-4;
        if (drawing.height() <= Layout.contentHeight() && layout.contentFill() && !styled(layout)) {
            band(rows[0],-154,-153,dy,16,layout.controlTheme().border());
            band(rows[0],153,154,dy,16,layout.controlTheme().border());
            band(rows[0],-153,153,dy,16,layout.controlTheme().background());
        }
        var root = (FormPage<?>)layout.root();
        var anchors = ControlSkin.anchors(root);
        int index = 0;
        for (var command : drawing.commands())
            if (command instanceof NativeControl c) {
                backing(rows[0],root,index,c,layout.theme(),anchors.get(index));
                index++;
            }
    }

    private void paintCommands(Drawing<?> drawing, BuildScope scope, Consumer<String> warn, boolean form) {
        var paint = new LayoutPaint(rows,sprites,shift);
        var errors = new StringJoiner(", ");
        var commands = drawing.commands();
        for (int i=0; i<commands.size(); i++) {
            if (form && commands.get(i) instanceof NativeControl) continue;
            i += layer(paint,commands.get(i),commands.subList(i+1,commands.size()),scope,errors);
        }
        paint.flush();
        if (errors.length()>0) warn.accept("Icon alignment: "+errors
                + ". Space the centers of player heads and 8-pixel icons vertically in multiples of 9 pixels."
                + " Leave 8 pixels free below the content for alignment."
                + " At any spacing, 16-pixel item sprites stay within 1 pixel of the requested position.");
    }

    private void checkSize(Component title, Component message, Component exitLabel, int count, boolean form, Consumer<String> warn) {
        var totals = new HashMap<String,Long>();
        totals.put("title",(long)bytes(title));
        totals.put("leave",(long)bytes(exitLabel));
        var sizes = new HashMap<Component,Integer>();
        long bytes = totals.get("title")+totals.get("leave")+bytes(message.children(List.of(Component.newline())))
                - bytes(Component.newline()) + (long)(count-1)*(bytes(Component.newline())+2);
        for (var row : rows) bytes += row.account(totals,sizes);
        if (form) {
            // FormPageInputs checks the full total after adding the native fields and buttons.
            if (bytes > FormSize.LIMIT) throw new FormSize(bytes, "Drawing only. " + totals);
            return;
        }
        if (bytes > 160 * 1024) {
            String largest = Collections.max(totals.entrySet(),Map.Entry.comparingByValue()).getKey();
            String detail = "Layout size " + bytes + " bytes, largest category " + largest + " (" + totals.get(largest) + " bytes), " + totals;
            if (bytes > 262144) throw new Failure("size",detail);
            warn.accept(detail + ". Above 256 KiB the page falls back to a plain dialog.");
        }
    }

    // The controls shader exposes this part of the scrolling plate. The main pack
    // alone keeps the opaque native widget and its translucent label overlay.
    private void backing(LayoutRow row, FormPage<?> root, int index, NativeControl c, Theme theme, boolean anchor) {
        var r = c.rect();
        int half = r.width()/2;
        int caption = 0;
        int color;
        if (c.input() instanceof TextInput) {
            caption = CAPTION;
            color = root.background(index,root.band(theme)<16 ? 0xffffff : 0);
        } else if (c.input() instanceof SliderInput) {
            color = root.track(index,half==55 ? 0xb8d6f7 : 0x3d5775);
            if (half==55) {
                // The count mask paints the first four rows when it overlaps this box.
                boolean overlap = ControlSkin.countOverlapsValue(root,index);
                band(row,anchor ? 56 : 78,anchor ? 148 : 134,r.y()+(overlap ? 8 : 6),16,ControlSkin.valueBackground(theme));
            }
        } else return;
        int end = r.y()+4+r.height();
        for (int y=r.y()+4+caption; y<end; y+=16)
            band(row,-half,half,Math.min(y,end-16),16,ControlSkin.pigment(color));
    }

    // The native 108x20 button starts 6px above the label line. Keep the top and side
    // focus rims, cover the bottom 5px with four rows of padding and the final border.
    private <A> Component submit(FormPage<A> root, BuildScope scope, Layout<?> layout, int height) {
        var row = new LayoutRow(sprites,0,false);
        var theme = scope.theme();
        int fill = layout.controlTheme().background();
        int edge = layout.controlTheme().border();
        extraRows = root.controls().size();
        boolean standard = !sheet && layout.contentFill() && extraRows == 0 && !styled(layout);
        if (!sheet && layout.contentFill() && !standard) {
            var style = layout.parts().style(theme,LayoutPart.PLATE,layout.partState());
            int end = height+38;
            int total = end+22*extraRows;
            if (extraRows > 0) actionPlate = style;
            new PlatePaint(this,style,theme,total,end-20,end-5,end-14,row).paint();
        }
        if (standard) PlatePaint.submitSides(this,row,edge,fill);
        Node<?> custom = root.face(scope.withSize(108,15),-1,FormPart.SUBMIT,-1,
                Node.<A>text(root.form().submit()).overflow(Node.Overflow.ELLIPSIS));
        submitFace(row,scope,custom,fill,standard);
        if (sheet) coverButtonEdge(row,54,theme);
        else submitBottom(row,layout,height,standard,theme);
        if (custom == null)
            centered(row,scope.resolve().apply(root.form().submit()),scope,FontSize.BODY,96,theme.surface(),-2);
        return row.finish();
    }

    /** A drawn face is 15px high. Hides the last 5px of the native button. */
    private void coverButtonEdge(LayoutRow row, int half, Theme theme) {
        band(row,-half,half,9,4,theme.background());
        band(row,-half,half,13,1,theme.background());
    }

    private void submitBottom(LayoutRow row, Layout<?> layout, int height, boolean standard, Theme theme) {
        if (layout.contentFill() && !standard) {
            int end = height+38;
            var style = layout.parts().style(theme,LayoutPart.PLATE,layout.partState());
            new PlatePaint(this,style,theme,end+22*extraRows,end-5,extraRows==0 ? end+4 : end,end-14,row).paint();
        } else if (standard) {
            int half = smoothPlate ? 138 : 150;
            band(row,-half,half,9,4,layout.controlTheme().background());
            band(row,-half,half,13,1,layout.controlTheme().border());
        }
    }

    private void submitFace(LayoutRow row, BuildScope scope, Node<?> custom, int fill, boolean standard) {
        if (custom != null) {
            band(row,-54,54,-6,16,fill);
            // Rows -6 through 8 belong to the face. Padding begins at row 9.
            Node<?> face = custom;
            if (face instanceof Node.Label<?>)
                face = Node.align(Node.Alignment.CENTER,Node.Alignment.CENTER,face);
            row.put(0,face(face,scope,108,15,FormPart.SUBMIT),0);
        } else {
            var tile = sprites.tile("leave/0",0);
            row.paint(-2*tile.width(),tile,TextColor.color(scope.theme().accent()));
            // The standard plate and the window plate hide just the bottom of the native rim.
            if (standard || sheet) band(row,-53,53,8,1,0);
        }
    }

    void band(LayoutRow row, int left, int right, int dy, int height, int color) {
        for (int x=left; x<right;) {
            // Four adjacent 16px tiles share one translation and three negative spaces.
            int width = dy>=9 && height==16 && right-x>=64 ? 64 : Integer.highestOneBit(Math.min(16,right-x));
            var tile = dy>=0 && dy<9 ? sprites.tile((dy+height<7 ? "paint/" : "solid/")+width+"x"+height,dy) : sprites.under(width,height,dy);
            row.paint(x*4,tile,TextColor.color(color));
            x += width;
        }
    }

    // The client draws a white outline before the message. Cover only that pixel,
    // outside the 288-wide content area, without painting over the title's image.
    private void coverFocusOutline(int bottomRow, int color) {
        int bottom = rows.length*9+3;
        band(rows[0],-150,150,-4,1,color);
        band(rows[bottomRow],-150,150,bottom-9*bottomRow,1,color);
        for (int y=-4; y<=bottom; y+=16) {
            int dy = Math.min(y,bottom-15);
            band(rows[0],-150,-149,dy,16,color);
            band(rows[0],149,150,dy,16,color);
        }
    }

    private boolean styled(Layout<?> layout) {
        if (!layout.parts().custom(layout.theme(),LayoutPart.PLATE)) return false;
        var s = layout.parts().style(layout.theme(),LayoutPart.PLATE,layout.partState());
        return s.shadow() || s.borderWidth()!=1 || s.topLeftRadius()!=7 || s.topRightRadius()!=7
                || s.bottomLeftRadius()!=7 || s.bottomRightRadius()!=7;
    }

    void plate(LayoutRow row, Layout<?> layout, int count) {
        row.kind = "plate";
        // The 300px focus rectangle fits inside the 308px panel even on its shortest scanline.
        // Overlap the rounded halves by 8px so their inner cutouts never expose the center.
        boolean panel = layout.appearance()==Layout.Appearance.PANEL || layout.root() instanceof FormPage<?>;
        var plate = sprites.tile(panel ? "plate/"+count : "full/plate",0);
        int half = panel ? 154 : 150;
        int[] offsets = {-half,half-plate.width()};
        for (int x : offsets)
            row.put(x*4,glyph(plate).color(TextColor.color(layout.controlTheme().background())),plate.advance4());
        if (panel) {
            for (int x : offsets) {
                var edge = sprites.tile((x == -half ? "left/" : "right/")+count,0);
                row.put(x*4,glyph(edge).color(TextColor.color(layout.controlTheme().border())),edge.advance4());
            }
        }
    }

    private int layer(LayoutPaint paint, DrawCommand command, List<DrawCommand> later, BuildScope scope, StringJoiner errors) {
        var bounds = bounds(command);
        if (bounds != null && covered(bounds,later)) return 0;
        switch (command) {
            case Hit ignored -> { /* Clicks precede the plate. */ }
            case Curve c -> { return new CurvePaint(paint,rows,shift,control).shape(c,later); }
            case Box b -> {
                if (scope.measure() instanceof TextMeasure.Curves && (b.topLeftRadius()>0 || b.topRightRadius()>0
                        || b.bottomLeftRadius()>0 || b.bottomRightRadius()>0)) {
                    new CurvePaint(paint,rows,shift,control).box(b);
                } else paint.box(b);
            }
            case Icon icon -> icon(paint,icon,errors);
            case Line line -> {
                int center = shift+line.y()+line.size().pixels()/2;
                var row = rows[center/9];
                int dy = control ? Math.clamp(center-controlCenter,-4,4) : center%9-4;
                for (var part : visible(line,later)) {
                    var ink = fonts.inkBounds(part,bounds(part).width(),control ? 6 : center/9*9,dy);
                    paint.foreground(ink,center/9,() -> {
                        row.kind = "Line";
                        text(row,part,dy);
                    });
                }
            }
            case Sprite s -> sprite(paint,s);
            case Image image -> {
                var r = image.rect();
                int y = r.y()+shift;
                var tile = images == null ? null : images.image(image.reference(),r,y%9);
                if (tile != null && !Component.empty().equals(tile.glyph())) {
                    paint.foreground(new Rect(r.x(),y,r.width(),r.height()),y/9,() -> {
                        rows[y/9].kind = "Image";
                        rows[y/9].put((r.x()-144)*4,tile.glyph(),0,(r.width()+1)*4,-(r.width()+1)*4);
                    });
                }
            }
            case NativeControl ignored -> throw new Failure("control","NativeControl needs a form page");
        }
        return 0;
    }

    /** Leaves out the characters under a later box. A box painted over them can come before this line's row,
     * because the text on top of the box may belong to an earlier row. */
    private List<Line> visible(Line line, List<DrawCommand> later) {
        int height = line.size().pixels();
        var boxes = later.stream().filter(c -> c instanceof Box b && b.fill()!=null
                && b.rect().y()<=line.y() && b.rect().y()+b.rect().height()>=line.y()+height).toList();
        if (boxes.isEmpty()) return List.of(line);
        var result = new ArrayList<Line>();
        var runs = new ArrayList<Run>();
        var cursor = fonts.cursor(line.size());
        int start = 0;
        int before = 0;
        for (var run : line.runs()) {
            var text = new StringBuilder();
            for (int cp : run.text().codePoints().toArray()) {
                cursor.add(cp,run.bold());
                int after = cursor.width(false,false);
                if (!covered(new Rect(line.x()+(before+after)/2,line.y(),1,height),boxes)) {
                    if (text.isEmpty() && runs.isEmpty()) start = before;
                    text.appendCodePoint(cp);
                } else if (!text.isEmpty() || !runs.isEmpty()) {
                    runs.add(new Run(text.toString(),run.color(),run.bold()));
                    result.add(new Line(runs,line.x()+start,line.y(),line.size()));
                    runs.clear();
                    text.setLength(0);
                }
                before = after;
            }
            if (!text.isEmpty()) runs.add(new Run(text.toString(),run.color(),run.bold()));
        }
        if (!runs.isEmpty()) result.add(new Line(runs,line.x()+start,line.y(),line.size()));
        return result;
    }

    private Rect bounds(DrawCommand command) {
        return switch (command) {
            case Line l -> new Rect(l.x(),l.y(),fonts.width(l.runs(),l.size()),l.size().pixels());
            case Icon i -> new Rect(i.x(),i.y(),i.size(),i.size());
            case Curve c -> c.rect();
            case Sprite sprite -> sprite.rect();
            case Image image -> image.rect();
            default -> null;
        };
    }

    private static boolean covered(Rect r, List<DrawCommand> later) {
        for (var command : later) {
            if (command instanceof Box b && b.fill()!=null && LayoutPaint.covers(b,r)) return true;
        }
        return false;
    }

    static int bytes(Component value) {
        return GsonComponentSerializer.gson().serialize(value).getBytes(StandardCharsets.UTF_8).length;
    }

    private Component title(Layout<?> layout, BuildScope scope) {
        var image = images == null ? null : images.background(layout.backgroundImage());
        if (image != null && Component.empty().equals(image.glyph())) image = null;
        boolean panel = layout.appearance() == Layout.Appearance.PANEL;
        if (panel && image == null) return Component.empty();
        var row = new LayoutRow(sprites,151,true);
        if (!panel) fullBackground(row, scope);
        if (image != null) row.put(-6*image.width(), image.glyph(), 0);
        return row.finish();
    }

    /** The header centers the title together with a 10px gap and the 20px warning button. */
    private Component sheetTitle(Layout<?> layout, List<DrawCommand> heading, BuildScope scope) {
        int left = 288;
        int right = 0;
        for (var command : heading) {
            var r = command instanceof Box b ? b.rect() : bounds(command);
            if (r == null) continue;
            left = Math.min(left,r.x());
            right = Math.max(right,r.x()+r.width());
        }
        // An even width keeps the plate centered over the 300px body.
        int width = Math.max(0,right-left+1) & ~1;
        int center = (width+30)/2;
        var theme = layout.controlTheme();
        var row = new LayoutRow(sprites,0,false);
        row.kind = "plate";
        for (int i=0; i<6; i++) {
            var tile = sprites.tile("full/"+i,0);
            for (int x : new int[]{-SHEET,SHEET-tile.width()}) row.paint((center+x)*4,tile,TextColor.color(theme.border()));
            for (int x : new int[]{1-SHEET,-tile.width()/2,SHEET-1-tile.width()}) row.paint((center+x)*4,tile,TextColor.color(theme.background()));
        }
        band(row,center-SHEET+1,center+SHEET-1,19,1,theme.border());
        var result = Component.text().append(row.finish());
        if (width > 0) result.append(ControlSkin.move(144-left),paintControl(heading,scope,10,true),ControlSkin.move(left-144+width));
        return result.build();
    }

    private int top(DrawCommand command) {
        return switch (command) {
            case Hit hit -> hit.rect().y();
            case Box box -> box.rect().y();
            case NativeControl control -> control.rect().y();
            default -> bounds(command).y();
        };
    }

    /** A caption is drawn before its text field, so it can carry the whole box. The next widget repeats only the border. */
    public Component fieldBackground(FormPage<?> root, int index, Theme theme, int height) {
        int half = root.width(index)/2;
        int fill = root.background(index,root.band(theme)<16 ? 0xffffff : 0);
        var row = new LayoutRow(sprites,0,false);
        int radius = root.radius(index);
        roundBox(row,half,CAPTION,height,radius,root.border(index,theme.border()));
        roundBox(row,half-1,CAPTION+1,height-2,Math.max(0,radius-1),
                LayoutPaint.blend(fill,root.background(index,theme.accent()),38,255));
        return Component.text().append(ControlSkin.move(half),row.finish(),ControlSkin.move(-half)).build();
    }

    private void roundBox(LayoutRow row, int half, int top, int height, int radius, int rgb) {
        int color = ControlSkin.pigment(rgb);
        var rim = new PlateRim();
        for (int i=0; i<radius; i++) {
            rim.line(top+i,-half,half,i,radius,radius,false);
            rim.line(top+height-1-i,-half,half,i,radius,radius,true);
        }
        rim.emit(row,color);
        int end = top+height-radius;
        for (int y=top+radius; y<end;) {
            int h = Integer.highestOneBit(Math.min(16,end-y));
            band(row,-half,half,y,h,color);
            y += h;
        }
    }

    private void fullBackground(LayoutRow row, BuildScope scope) {
        for (int i=0; i<6; i++) {
            var tile = sprites.tile("full/"+i,0);
            for (int x=-960; x<960; x+=160)
                row.put(x*4,glyph(tile).color(TextColor.color(scope.theme().background())),tile.advance4());
        }
    }

    private static Component hint(Component value) {
        return value.clickEvent(null).hoverEvent(null).children(value.children().stream().map(LayoutRenderer::hint).toList());
    }

    private Component leave(Component label, BuildScope scope) {
        var row = new LayoutRow(sprites,0,false);
        var tile = sprites.tile("leave/0",0);
        row.put(-2*tile.width(),glyph(tile).color(TextColor.color(scope.theme().accent())),tile.advance4());
        centered(row,label,scope,FontSize.BODY,96,scope.theme().surface(),0);
        return row.finish();
    }

    private void centered(LayoutRow row, Component value, BuildScope scope, FontSize size, int width, int color, int dy) {
        var local = BuildScope.of(scope.theme(),width,scope.locale(),fonts,t -> ((Text.Literal)t).component());
        var node = Node.text(local.singleLine(Text.literal(value))).size(size).color(color).bold(true).overflow(Node.Overflow.ELLIPSIS);
        var label = Drawing.record(node,local,size.pixels());
        collectClippedLabels(label,local);
        for (var c : label.commands()) if (c instanceof Line line) {
            int w = fonts.width(line.runs(),size);
            text(row,new Line(line.runs(),144-w/2,0,size),dy);
        }
    }

    private void text(LayoutRow row, Line line, int dy) {
        int pos = (line.x()-144)*4;
        var parts = line.runs();
        for (int i=0; i<parts.size();) {
            boolean bold = parts.get(i).bold();
            var span = Component.text();
            int advance = 0;
            while (i<parts.size() && parts.get(i).bold()==bold) {
                var part = parts.get(i++);
                for (var run : fonts.runs(part.text(),line.size(),false,dy)) {
                    span.append(Component.text(run.text(),TextColor.color(part.color())).font(run.font()));
                    advance = Math.addExact(advance,run.advance4());
                }
            }
            if (advance==0) continue;
            // All advances in a text span are positive. The last glyph defines its peak.
            var value = span.build().compact();
            row.put(pos,value,advance);
            if (bold) {
                pos += LayoutFonts.BOLD_OFFSET4;
                row.put(pos,value,advance);
            }
            pos += advance;
        }
    }

    private void sprite(LayoutPaint paintOrder, Sprite s) {
        int y = s.rect().y()+shift;
        String id = !animations && s.id().startsWith("motion/") ? s.id()+"/static" : s.id();
        // Short glyphs may start below the baseline. Use the previous row's last offsets.
        int first = sprites.firstOffset(id);
        if (y < first && sprites.topMask(id) != null) {
            for (var pixel : sprites.topMask(id)) {
                var rect = new Rect(s.rect().x()+pixel.x(),s.rect().y()+pixel.y(),1,1);
                paintOrder.box(new Box(rect,s.tint(),null,0,false));
            }
            return;
        }
        int bitmapRow = Math.max(0,(y-first)/9);
        LayoutSprites.Paint paint;
        try {
            paint = sprites.paint(id,y-9*bitmapRow);
        } catch (IllegalArgumentException unavailable) {
            String name = id.substring(0,Math.min(id.length(),96)).replaceAll("[^a-zA-Z0-9_./:-]","?");
            if (!sprites.known(id)) throw new Failure("sprite","Unknown sprite " + name);
            throw new Failure("offset","Sprite " + name + " does not support offset " + y%9);
        }
        Component image = switch (paint) {
            case LayoutSprites.Tile tile -> glyph(tile);
            case LayoutSprites.ObjectTile obj -> SpriteText.sprite(obj.atlas(),obj.sprite());
        };
        if (image == null) return; // The server cannot send it.
        if (id.startsWith("motion/scaled/")) {
            scaledMotion(paintOrder, s, id, y, image);
            return;
        }
        int row = paint instanceof LayoutSprites.ObjectTile ? (y+4)/9 : bitmapRow;
        int peak = paint instanceof LayoutSprites.Tile t && t.advance4()==0 ? (t.width()+1)*4 : paint.advance4();
        var r = s.rect();
        var area = new Rect(r.x(),paint instanceof LayoutSprites.ObjectTile ? row*9-1 : y,r.width(),r.height());
        paintOrder.foreground(area,row,() -> {
            rows[row].kind = "Sprite";
            rows[row].put((r.x()-144)*4,image.color(TextColor.color(s.tint())),paint.advance4(),peak,paint.advance4()-peak);
        });
    }

    private void scaledMotion(LayoutPaint paintOrder, Sprite s, String id, int y, Component image) {
        // Anchor at the bottom so the background on earlier rows is already painted.
        // 36 heights x 8 tile widths x 14 offsets (including native labels) fit in 12 bits.
        var rect = s.rect();
        int bottom = y + rect.height()-1;
        int line = control ? 0 : bottom/9;
        int dy = bottom - (control ? 6 : line*9);
        int size = id.contains("/spinner") ? rect.height()-1 : (rect.height()-1)%36*8+rect.width()-1;
        int dx = 1+size*14+dy;
        var value = Component.empty().append(CurveInk.offset(dx))
                .append(image.color(TextColor.color(s.tint()))).append(CurveInk.offset(-dx));
        int left = rect.x()+Math.min(0,rect.width()-8);
        paintOrder.motion(new Rect(rect.x(),y,rect.width(),rect.height()),line,() -> {
            rows[line].kind = "Sprite";
            rows[line].put((left-144)*4,value,32,36,-4);
        });
    }

    private void icon(LayoutPaint paint, Icon i, StringJoiner errors) {
        int y = i.y()+shift;
        int x = i.x()-144;
        Component object;
        if (i.icon() instanceof UiIcon.Item item) {
            String name = item.material().name().toLowerCase(Locale.ROOT);
            if (i.size() == 16) {
                var tile = sprites.item16(name,y%9);
                if (tile.isPresent()) {
                    paint.foreground(new Rect(i.x(),y-1,16,18),y/9,true,() -> {
                        rows[y/9].kind = "Icon";
                        rows[y/9].put(x*4,glyph(tile.get()),tile.get().advance4());
                    });
                    return;
                }
            }
            object = PanelLayout.sprite(name);
        } else object = SpriteText.head(((UiIcon.Head)i.icon()).playerId());
        int pad = (i.size()-8)/2;
        int row = LayoutHits.objectRow(y+pad);
        int dy = row*9-1-y-pad;
        if (Math.abs(dy)>1) errors.add("("+i.x()+","+i.y()+") dy="+dy);
        if (object != null) paint.foreground(new Rect(i.x()+pad,row*9-1,8,8),row,() -> {
            rows[row].kind = "Icon";
            rows[row].put((x+pad)*4,object,32);
        });
    }

    // A click covers the advance, including the gap after the last opaque column.
    private void clicks(int x, int top, int width, int height, Style style) {
        for (int y=top, bottom=top+height,h; y<bottom; y+=h) {
            h = Integer.highestOneBit(Math.min(64,bottom-y));
            int first = Math.max(0,7-h);
            int row = Math.max(0,(y-first)/9);
            int dy = y-9*row;
            for (int left=x, end=x+width; left<end;) {
                int w = Integer.highestOneBit(Math.min(128,end-left-1));
                var tile = sprites.tile("click/"+Math.max(1,w)+"x"+h,dy);
                rows[row].put((left-144)*4,glyph(tile).style(style.font(tile.font())),tile.advance4());
                left += tile.advance4()/4;
            }
        }
    }
}
