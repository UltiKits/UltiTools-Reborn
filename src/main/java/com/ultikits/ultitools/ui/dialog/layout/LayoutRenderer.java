package com.ultikits.ultitools.ui.dialog.layout;

import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.UiIcon;
import com.ultikits.ultitools.ui.dialog.ButtonRole;
import com.ultikits.ultitools.ui.dialog.panel.PanelLayout;
import com.ultikits.ultitools.ui.dialog.panel.ImageFrame;
import com.ultikits.ultitools.ui.layout.*;
import com.ultikits.ultitools.ui.layout.DrawCommand.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;
import net.kyori.adventure.nbt.api.BinaryTagHolder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.*;
import net.kyori.adventure.text.format.*;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.object.ObjectContents;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.jetbrains.annotations.ApiStatus;

import static com.ultikits.ultitools.ui.dialog.layout.LayoutRow.glyph;

/** Compiles one dialog completely before publishing any actions. */
@ApiStatus.Internal
public final class LayoutRenderer {
    private final LayoutFonts fonts;
    private final LayoutSprites sprites;
    private final ImageFrame images;
    private LayoutRow[] rows;
    private int shift;
    private final boolean animations;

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
        Failure(String message) { super(message); }
    }

    public PanelLayout.Page compile(Layout<?> layout, Drawing<?> drawing, LayoutHits hits, BuildScope scope,
                                    Component leave, Consumer<String> warn) {
        shift = hits.shift();
        int count = hits.rows();
        if (count > 18) throw new Failure("Layout exceeds 18 rows");
        rows = new LayoutRow[count];
        // A centered narrow line can reach the focus outline. Keep a full-width line for reflow.
        Arrays.setAll(rows, i -> new LayoutRow(sprites,i == 0 ? 136 : 146,false));
        hits.regions().forEach((hit, area) -> {
            var style = Style.style();
            if (hit.actionId() != null) style.clickEvent(ClickEvent.custom(LayoutHits.KEY,
                    BinaryTagHolder.binaryTagHolder("{u:\"" + hits.tokens().get(hit.actionId()) + "\"}")));
            if (hit.hint() != null) style.hoverEvent(HoverEvent.showText(Component.text(scope.resolve().apply(hit.hint()))));
            var event = style.build();
            for (var r : area) blocks(r.x(),r.y()+shift,r.width(),r.height(),event,true);
        });
        rows[0].kind = "plate";
        var plate = sprites.tile("plate/"+count,0);
        for (int x : new int[]{-150,0})
            rows[0].put(x*4,glyph(plate).color(TextColor.color(layout.theme().background())),plate.advance4());
        // Client lines paint in vertical order. Cull covered foreground before deferring item glyphs.
        var commands = drawing.commands();
        var icons = new ArrayList<Icon>();
        for (int index=0; index<commands.size(); index++) {
            var command = commands.get(index);
            var bounds = switch (command) {
                case Line l -> new Rect(l.x(),l.y(),fonts.width(l.text(),l.size(),l.bold()),l.size().pixels());
                case Icon i -> new Rect(i.x(),i.y(),i.size(),i.size());
                case Sprite sprite -> sprite.rect();
                case Image image -> image.rect();
                default -> null;
            };
            if (bounds != null && covered(bounds,commands.subList(index+1,commands.size()))) continue;
            for (var row : rows) row.kind = command.getClass().getSimpleName();
            switch (command) {
                case Hit ignored -> { }
                case Box b -> box(b);
                case Icon i -> icons.add(i);
                case Line line -> {
                    int center = shift+line.y()+line.size().pixels()/2;
                    text(rows[center/9],line,center%9-4);
                }
                case Sprite s -> sprite(s);
                case Image image -> {
                    var r = image.rect();
                    int y = r.y()+shift;
                    var tile = images == null ? null : images.image(image.reference(), r, y%9);
                    if (tile == null) box(new Box(r,scope.theme().surface(),scope.theme().border(),0,false));
                    else if (!Component.empty().equals(tile.glyph())) rows[y/9].put((r.x()-144)*4, tile.glyph(), 0, (r.width()+1)*4, -(r.width()+1)*4);
                }
                case NativeControl ignored -> throw new Failure("NativeControl needs a form page");
            }
        }
        for (var row : rows) row.kind = "Icon";
        icons.forEach(this::icon);
        var body = Component.text();
        for (int i=0; i<count; i++) {
            if (i>0) body.appendNewline();
            body.append(rows[i].finish());
        }
        LayoutRow.verify(rows);
        var title = title(layout,scope);
        var message = body.build();
        // Repeated hover text can be much larger than the packet budget. Never expand it as one string.
        var totals = new HashMap<String,Long>();
        totals.put("title",(long)bytes(title));
        totals.put("leave",(long)bytes(leave));
        var sizes = new HashMap<Component,Integer>();
        long bytes = totals.get("title")+totals.get("leave")+bytes(message.children(List.of(Component.newline())))
                - bytes(Component.newline()) + (long)(count-1)*(bytes(Component.newline())+2);
        for (var row : rows) bytes += row.account(totals,sizes);
        if (bytes > 65536) {
            String largest = Collections.max(totals.entrySet(),Map.Entry.comparingByValue()).getKey();
            String detail = "Layout size " + bytes + " bytes, largest category " + largest;
            if (bytes > 262144) throw new Failure(detail);
            warn.accept(detail);
        }
        var action = new PanelLayout.Action(leave,null,new ButtonRole.Cancel(),288);
        return new PanelLayout.Page(title,message,300,List.of(action),null,1,true,true);
    }

    private static boolean covered(Rect r, List<DrawCommand> later) {
        for (var command : later) if (command instanceof Box b && b.fill()!=null) {
            var box = b.rect();
            if (box.x() <= r.x() && box.y() <= r.y() && box.x()+box.width() >= r.x()+r.width()
                    && box.y()+box.height() >= r.y()+r.height()) return true;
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
        var row = new LayoutRow(sprites,152,true);
        if (!panel) for (int i=0; i<6; i++) {
            var tile = sprites.tile("full/"+i,0);
            for (int x=-960; x<960; x+=160)
                row.put(x*4,glyph(tile).color(TextColor.color(scope.theme().background())),tile.advance4());
        }
        if (image != null) row.put(-6*image.width(), image.glyph(), 0);
        if (panel) return row.finish();
        String label = scope.resolve().apply(layout.title());
        int w = fonts.width(label,FontSize.TITLE,true);
        text(row,new Line(label,144-w/2,0,FontSize.TITLE,scope.theme().text(),true),0);
        return row.finish();
    }

    private void text(LayoutRow row, Line line, int dy) {
        int pos = (line.x()-144)*4;
        for (var run : fonts.runs(line.text(),line.size(),line.bold(),dy)) {
            var value = Component.text(run.text(),TextColor.color(line.color())).font(run.font())
                    .decoration(TextDecoration.BOLD,line.bold());
            int[] steps = run.text().codePoints().map(cp -> fonts.runs(Character.toString(cp),line.size(),line.bold(),dy)
                    .stream().mapToInt(LayoutFonts.Run::advance4).sum()).toArray();
            row.put(pos,value,run.advance4(),steps);
            pos += run.advance4();
        }
    }

    private void sprite(Sprite s) {
        int y = s.rect().y()+shift;
        String id = !animations && s.id().startsWith("motion/") ? s.id()+"/static" : s.id();
        var paint = sprites.paint(id,y%9);
        Component image = switch (paint) {
            case LayoutSprites.Tile tile -> glyph(tile);
            case LayoutSprites.ObjectTile obj -> Component.object(ObjectContents.sprite(obj.atlas(),obj.sprite()));
        };
        int row = paint instanceof LayoutSprites.ObjectTile ? (y+4)/9 : y/9;
        int peak = paint instanceof LayoutSprites.Tile t && t.advance4()==0 ? (t.width()+1)*4 : paint.advance4();
        rows[row].put((s.rect().x()-144)*4,image.color(TextColor.color(s.tint())),paint.advance4(),peak,paint.advance4()-peak);
    }

    private void icon(Icon i) {
        int y = i.y()+shift, x = i.x()-144;
        ObjectContents object;
        if (i.icon() instanceof UiIcon.Item item) {
            String name = item.material().name().toLowerCase(Locale.ROOT);
            if (i.size() == 16) {
                var tile = sprites.item16(name,y%9);
                if (tile.isPresent()) {
                    rows[y/9].put(x*4,glyph(tile.get()),tile.get().advance4());
                    return;
                }
            }
            object = PanelLayout.sprite(name);
        } else object = ObjectContents.playerHead(((UiIcon.Head)i.icon()).playerId());
        int pad = (i.size()-8)/2;
        if (object != null) rows[(y+pad+4)/9].put((x+pad)*4,Component.object(object),32);
    }

    private void box(Box b) {
        var r = b.rect();
        if (r.width()==0 || r.height()==0) return;
        if (b.shadow()) round(r.x()+1,r.y()+shift+1,r.width(),r.height(),b.radius(),0x324059,false);
        if (b.fill()!=null) round(r.x(),r.y()+shift,r.width(),r.height(),b.radius(),b.fill(),false);
        if (b.border()!=null) round(r.x(),r.y()+shift,r.width(),r.height(),b.radius(),b.border(),true);
    }

    private void round(int x, int y, int w, int h, int radius, int tint, boolean outline) {
        int r = Math.min(radius,Math.min(w,h)/2);
        var style = Style.style(TextColor.color(tint));
        for (int i=0; i<h;) {
            int edge = Math.min(i,h-1-i);
            int pad = edge >= r ? 0 : r-(int)Math.round(Math.sqrt(r*r-Math.pow(r-edge-0.5,2)));
            int inset = Math.max(r,outline ? 1 : 0);
            int span = i == inset ? Math.max(1,h-2*inset) : 1;
            if (outline && edge>0) {
                blocks(x+pad,y+i,1,span,style,false);
                blocks(x+w-1-pad,y+i,1,span,style,false);
            } else blocks(x+pad,y+i,w-2*pad,span,style,false);
            i += span;
        }
    }

    // A click covers the advance, including the gap after the last opaque column.
    private void blocks(int x, int y, int width, int height, Style style, boolean hit) {
        for (int bottom=y+height,h; y<bottom; y+=h) {
            h = Integer.highestOneBit(Math.min(hit ? 64 : 128,bottom-y));
            int first = Math.max(0,7-h);
            int row = Math.max(0,(y-first)/9);
            int dy = y-9*row;
            String kind = hit ? "click/" : y < first ? "paint/" : "solid/";
            for (int left=x, end=x+width; left<end;) {
                int w = Integer.highestOneBit(Math.min(128,end-left-(hit ? 1 : 0)));
                var tile = sprites.tile(kind+Math.max(1,w)+"x"+h,dy);
                rows[row].put((left-144)*4,glyph(tile).style(style.font(tile.font())),tile.advance4());
                left += hit ? tile.advance4()/4 : w;
            }
        }
    }
}
