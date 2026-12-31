package com.ultikits.ultitools.ui.dialog.layout;

import com.google.gson.Gson;
import com.ultikits.ultitools.ui.layout.Rect;
import com.ultikits.ultitools.ui.dialog.panel.PanelPack;
import com.ultikits.ultitools.ui.dialog.panel.PanelSprites;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import net.kyori.adventure.key.Key;
import org.jetbrains.annotations.ApiStatus;

@ApiStatus.Internal
public final class LayoutSprites {
    static final String ROOT = "assets/ultitools/";
    static final String BASE = "l" + PanelPack.VERSION + "/";
    private static final String MOVE_PREFIX = "u"+PanelPack.VERSION+"m.";
    private static final String PREFIX = "ultitools.l" + PanelPack.VERSION + ".";
    static final List<String> ITEM_SHIFTS = List.of(new String(asset("item-shifts.txt"), StandardCharsets.UTF_8).trim().split(" "));
    public static final LayoutSprites INSTANCE = new LayoutSprites(LayoutAssets::register);

    private final Map<String,Item> items = new TreeMap<>();
    private final Map<String,String> itemIds = new HashMap<>();
    private final Map<String,ObjectTile> objects = new TreeMap<>();
    private final Map<String,byte[]> contributions = new TreeMap<>();
    private final Map<String, Cell> cells = new TreeMap<>();
    private final Map<String, Sheet> sheets = new TreeMap<>();
    private final Map<String, List<String>> runs = new TreeMap<>();
    private final Map<String, List<Rect>> topMasks = new HashMap<>();
    private final Map<String, Integer> offsets = new HashMap<>();
    private final Map<String, String> glyphs = new TreeMap<>();
    private final Map<String, String> keys = new HashMap<>();
    private final Map<String, byte[]> images = new TreeMap<>();

    @ApiStatus.Internal
    public sealed interface Paint permits Tile, ObjectTile { int advance4(); }
    @ApiStatus.Internal
    public record ObjectTile(Key atlas, Key sprite, int advance4) implements Paint {}
    @ApiStatus.Internal
    public record Tile(Key font, String translationKey, int advance4, int width, int height) implements Paint {}
    @ApiStatus.Internal private record Cell(int w, int h, int advance, int start, int count) {}
    @ApiStatus.Internal private record Sheet(String file, int height, int ascent, int count, int cols, List<String> ids) {}
    @ApiStatus.Internal private record Item(int index, int width) {}

    LayoutSprites(java.util.function.Consumer<LayoutSprites> register) {
        registerDefaults();
        register.accept(this);
        if (cells.size() > 0x17ff) throw new IllegalArgumentException("Sprite range exhausted");
        cells.keySet().forEach(id -> glyphs.put(id, Character.toString(0xe000 + glyphs.size())));
        runs.forEach(this::addRun);
        if (!Collections.disjoint(objects.keySet(),cells.keySet()) || !Collections.disjoint(items.keySet(),cells.keySet())
                || !Collections.disjoint(objects.keySet(),items.keySet())) throw new IllegalArgumentException("Duplicate sprite");
        cells.keySet().forEach(id -> keys.put(id, PREFIX + Integer.toString(keys.size(),36)));
    }

    private void registerDefaults() {
        var strokes = new ArrayList<String>();
        for (int h = 1; h <= 128; h *= 2) {
            for (int w = 1; w <= 128; w *= 2) {
                String size = w + "x" + h;
                int scale = Math.min(w,h);
                rectangle("solid/"+size, w, h, w/scale, h/scale, h, 7, 9);
                // A one-pixel click strip needs triple resolution. Split 128 into two 64s at the caller.
                if (w != 1 || h < 128) rectangle("click/"+size, w, h, w/scale, w == 1 ? 3*h : h/scale, h, 7, 9);
                if (h < 7) {
                    strokes.add("paint/"+size);
                    add("paint/"+size,new Cell(w,h,w+1,0,7-h));
                }
            }
        }
        images.put("paint.png",asset("paint.png"));
        sheets.put("paint",new Sheet("paint.png",7,7,6,8,strokes));
        for (String name : List.of("under.png","under16.png","narrow.png","wide.png")) images.put(name,asset(name));
        for (int i=0; i<6; i++) rectangle("full/"+i, 160, 180, 8, 9, 180, 20-180*i, 1);
        for (int i=1; i<=18; i++) {
            String id = "plate/"+i;
            images.put(id+".png",asset(id+".png"));
            var halves = List.of(id,"left/"+i,"right/"+i);
            for (String half : halves) add(half,new Cell(158,9*i+8,159,0,1));
            sheets.put(id,new Sheet(id+".png",9*i+8,11,1,3,halves));
        }
        // Cover the stone interior while retaining the native one-pixel focus rim.
        rectangle("leave/0",106,18,53,9,18,12,1);
        rectangle("full/plate",150,170,15,17,170,11,1);
        registerItems();
    }

    private void registerItems() {
        for (String line : new String(asset("items.txt"), StandardCharsets.UTF_8).lines().toList()) {
            String[] parts = line.split(" ");
            items.put("item16/"+parts[0],new Item(items.size(),Integer.parseInt(parts[1])));
        }
        var names = new String(asset("item/icons.txt"), StandardCharsets.UTF_8);
        var ids = Arrays.stream(names.split("\\s+")).map(n -> n.equals("-") ? "" : "item16/"+n).toList();
        registerAtlas("item/icons.png",16,16,ids);
        // Resolve once. Keep texture indices and the generated vanilla font batches unchanged.
        items.keySet().forEach(id -> itemIds.put(id.substring(7),id));
        for (String id : ids) if (!id.isEmpty()) itemIds.put(id.substring(7),id);
        for (var material : org.bukkit.Material.values()) {
            String name = material.name().toLowerCase(Locale.ROOT);
            if (itemIds.containsKey(name)) continue;
            String id = itemIds.get(PanelSprites.modelFace(name));
            if (id != null) itemIds.put(name,id);
        }
    }

    private void addRun(String id, List<String> parts) {
        Cell first = cells.get(parts.getFirst());
        for (String part : parts) {
            Cell c = cells.get(part);
            if (c == null || c.count != 9 || c.w != first.w || c.h != first.h || c.advance == 0)
                throw new IllegalArgumentException(id);
        }
        add(id, new Cell(first.w, first.h, 0, first.start, 9));
    }

    private void add(String id, Cell cell) {
        if (id.isBlank() || cells.putIfAbsent(id,cell) != null) throw new IllegalArgumentException(id);
    }

    private void rectangle(String id, int w, int h, int pw, int ph, int height, int ascent, int count) {
        int rows = ph;
        boolean click = id.startsWith("click/");
        String file = (click ? "c/" : "r/")+pw+"_"+ph+"_"+rows+".png";
        try { images.putIfAbsent(file, PanelPack.white(pw, ph, rows, click ? 1 : 255)); }
        catch (IOException e) { throw new UncheckedIOException(e); }
        int start = Math.max(0,ascent-height);
        add(id, new Cell(w,h,Math.round(pw*(float)height/ph)+1,start,count));
        sheets.put(id,new Sheet(file,height,ascent-start,count,1,List.of(id)));
    }

    void registerObject(String id, ObjectTile tile) {
        if (!keys.isEmpty() || id.isBlank() || objects.putIfAbsent(id,Objects.requireNonNull(tile)) != null)
            throw new IllegalArgumentException(id);
    }

    /** Full ZIP path, e.g. assets/ultitools/textures/item/spinner.png. */
    void addFile(String path, byte[] bytes) {
        if (!keys.isEmpty() || !path.matches("assets/[a-z0-9_.-]+/([a-z0-9_.-]+/)*[a-z0-9_.-]+")
                || path.contains("..") || contributions.putIfAbsent(path,bytes.clone()) != null)
            throw new IllegalArgumentException(path);
    }

    List<Rect> topMask(String id) { return topMasks.get(id); }

    int firstOffset(String id) {
        Cell cell = cells.get(id);
        return cell == null ? 0 : cell.start;
    }

    boolean known(String id) {
        return cells.containsKey(id) || objects.containsKey(id) || items.containsKey(id);
    }

    public Paint paint(String id, int dy) {
        ObjectTile object = objects.get(id);
        return object != null ? object : tile(id,dy);
    }

    /** Stack equal-sized atlas cells, returning the cursor to the origin. */
    void registerRun(String id, List<String> tileIds) {
        if (!keys.isEmpty() || tileIds.isEmpty() || runs.putIfAbsent(id,List.copyOf(tileIds)) != null)
            throw new IllegalArgumentException(id);
    }

    /** Relative PNG under dialog-assets, empty identifiers skip cells. */
    void registerAtlas(String path, int cellPx, int size, List<String> ids) {
        registerAtlas(path, size, ids, cellPx, cellPx, size, 0, i -> 0);
    }

    /** Keep the logical square and advance while storing only the ink-bearing rectangle at 2x. */
    void registerCroppedAtlas(String path, int size, List<String> ids, int width, int height,
                              int top, java.util.function.IntUnaryOperator left) {
        registerAtlas(path, size, ids, 2*width, 2*height, height, top, left);
    }

    private void registerAtlas(String path, int size, List<String> ids, int pw, int ph, int height,
                               int top, java.util.function.IntUnaryOperator left) {
        validateAtlas(path, size, pw, ph, top, height);
        byte[] png = asset(path);
        var reader = ImageIO.getImageReadersByFormatName("png").next();
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(png))) {
            reader.setInput(stream, true, true);
            var image = reader.read(0);
            int cols = registerGrid(path, png, image, pw, ph, ids);
            int start = Math.max(0,7-size);
            for (int i=0; i<ids.size(); i++) {
                if (ids.get(i).isEmpty()) continue;
                int offset = left.applyAsInt(i);
                if (offset < 0 || offset + pw*height/ph > size) throw new IllegalArgumentException(path);
                if (offset != 0) offsets.put(ids.get(i),offset);
                // Short chart cells cannot use a previous text row at the very top of a full page.
                if (start > 0 && ids.get(i).startsWith("chart/")) {
                    topMasks.put(ids.get(i), chartMask(image, i, cols, pw, ph, size));
                }
                int right = rightEdge(image, i%cols*pw, i/cols*ph, pw, ph);
                add(ids.get(i), new Cell(size,size,offset+Math.round(right*((float)height/ph))+1,start,9));
            }
            sheets.put("@"+path,new Sheet(path,height,7-start-top,9,cols,List.copyOf(ids)));
        } catch (IOException e) { throw new UncheckedIOException(e); }
        finally { reader.dispose(); }
    }

    private static List<Rect> chartMask(BufferedImage image, int i, int cols, int pw, int ph, int size) {
        var mask = new ArrayList<Rect>();
        for (int y=0; y<size; y++) for (int x=0; x<size; x++) {
            int pixel = image.getRGB(i%cols*pw+x*pw/size, i/cols*ph+y*ph/size);
            if ((pixel >>> 24) >= 128) mask.add(new Rect(x,y,1,1));
        }
        return List.copyOf(mask);
    }

    private void validateAtlas(String path, int size, int pw, int ph, int top, int height) {
        validateAtlas(path, pw, size);
        if (ph < 1 || ph > 256 || top < 0 || top+height > size) throw new IllegalArgumentException(path);
    }

    private int registerGrid(String path, byte[] png, BufferedImage image, int pw, int ph, List<String> ids) {
        int cols = image.getWidth()/pw;
        if (image.getWidth()%pw != 0 || image.getHeight()%ph != 0 || cols*(image.getHeight()/ph) != ids.size()
                || images.putIfAbsent(path,png) != null) throw new IllegalArgumentException(path);
        return cols;
    }

    private void validateAtlas(String path, int cellPx, int size) {
        if (!keys.isEmpty() || !path.matches("[a-z0-9_-]+/[a-z0-9_/-]+[.]png") || size < 1 || size > 255 || cellPx < 1 || cellPx > 256)
            throw new IllegalArgumentException(path);
    }

    private static int rightEdge(BufferedImage image, int left, int top, int pw, int ph) {
        int right = 0;
        for (int y=0; y<ph; y++) for (int x=pw-1; x>=right; x--)
            if (image.getRGB(left+x,top+y) >>> 24 != 0) right = x+1;
        return right;
    }

    private static boolean raised(String id) {
        return switch (id.replace("click/", "solid/")) { case "solid/128x16","solid/32x16","solid/8x16","solid/4x16" -> true; default -> false; };
    }

    /** Top offset max(0,7-height)..+8. Use paint/ for smaller offsets without clicks, full/ at 0. */
    public Tile tile(String id, int dy) {
        if (items.containsKey(id)) return item16(id.substring(7),dy).orElseThrow();
        Cell c = cells.get(id);
        if (c == null) throw new IllegalArgumentException(id);
        int n = dy-c.start;
        if ((n < 0 || n >= c.count) && !(dy == -4 && raised(id))) throw new IllegalArgumentException(id+" at "+dy);
        return new Tile(Key.key("ultitools",BASE+"g"+n),keys.get(id),4*c.advance,c.w,c.h);
    }

    /** Draw last. Other packs may change the rightmost opaque column. Empty means center an 8px object. */
    public Optional<Tile> item16(String name, int dy) {
        if (dy < 0 || dy > 8) throw new IllegalArgumentException("dy");
        String id = itemIds.get(name);
        if (id == null) return Optional.empty();
        Item item = items.get(id);
        if (item == null) return Optional.of(tile(id,dy));
        return Optional.of(new Tile(Key.key("ultitools",BASE+"i"+item.index/128+"_"+itemOffset(dy)),
                itemKey(item.index),4*item.width,16,16));
    }

    // The bundled sheet covers every offset. Vanilla fonts use the nearest generated shift.
    OptionalInt itemOffset(String name, int dy) {
        String id = itemIds.get(name);
        if (id == null) return OptionalInt.empty();
        return OptionalInt.of(items.containsKey(id) ? itemOffset(dy) : dy);
    }

    static int itemOffset(int dy) {
        return Integer.parseInt(ITEM_SHIFTS.get(dy*ITEM_SHIFTS.size()/9));
    }

    static int batches() { return Math.ceilDiv(INSTANCE.items.size(),128); }
    private static String itemKey(int i) { return "ulti"+PanelPack.VERSION+".i"+Integer.toString(i,36); }

    /** Signed quarter pixels. Apply each translation in order without bold. */
    public List<Tile> move4(int distance4) {
        var result = new ArrayList<Tile>();
        int remaining = distance4;
        while (remaining != 0) {
            int d = remaining/4 == 0 ? remaining : 4*Math.clamp(remaining/4,-326,326);
            result.add(new Tile(Key.key("ultitools",BASE+"m"),MOVE_PREFIX+d,d,0,0));
            remaining -= d;
        }
        return result;
    }

    private static String shift(Map<Integer,String> advances, int distance) {
        if (distance == 0) return "";
        // Sprite glyphs end before U+F800. Allocate the remaining private-use codes by distance.
        return advances.computeIfAbsent(distance, d -> {
            if (advances.size() >= 256) throw new IllegalArgumentException("Sprite shift range exhausted");
            return Character.toString(0xf800 + advances.size());
        });
    }

    private static String move(int d) { return Character.toString(0xe600+d); }
    static byte[] asset(String name) {
        try (var in = LayoutSprites.class.getResourceAsStream("/dialog-assets/"+name)) {
            if (in == null) throw new FileNotFoundException(name);
            return in.readAllBytes();
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    static void font(Map<String,byte[]> files, String name, List<?> providers) {
        files.put(ROOT+"font/"+BASE+name+".json",new Gson().toJson(Map.of("providers",providers)).getBytes(StandardCharsets.UTF_8));
    }

    public void write(Map<String,byte[]> files, Map<String,String> lang) {
        lang.put(PREFIX+"edges","%s");
        for (int i=0; i<items.size(); i++) lang.put(itemKey(i),Character.toString(0xe000+i));
        writeUnder(files,lang);
        ControlSkin.write(files,lang);
        images.forEach((path,png) -> files.put(ROOT+"textures/"+BASE+path,png.clone()));
        var shifts = new TreeMap<Integer,String>();
        glyphs.forEach((id,g) -> lang.put(keys.get(id),shift(shifts, offsets.getOrDefault(id,0))+g));
        var advances = new TreeMap<String,Number>();
        for (int d=-1304; d<=1304; d++) if (d%4 == 0 || Math.abs(d)<4) {
            advances.put(move(d),d/4.0);
            lang.put(MOVE_PREFIX+d,move(d));
        }
        font(files,"m",List.of(new TreeMap<>(Map.of("type","space","advances",advances))));
        runs.forEach((id, parts) -> {
            var line = new StringBuilder();
            int cursor = 0;
            for (String part : parts) {
                line.append(shift(shifts, offsets.getOrDefault(part,0)-cursor)).append(glyphs.get(part));
                cursor = cells.get(part).advance;
            }
            line.append(shift(shifts,-cursor));
            lang.put(keys.get(id),line.toString());
        });
        var spaces = new TreeMap<String,Integer>();
        shifts.forEach((distance,code) -> spaces.put(code,distance));
        for (int n : new int[]{-4,0,1,2,3,4,5,6,7,8}) writeFont(files, spaces, n);
        contributions.forEach((path,bytes) -> {
            if (files.putIfAbsent(path,bytes.clone()) != null) throw new IllegalArgumentException(path);
        });
    }

    // The mask supplies the remainder, the font supplies the signed row distance.
    Tile under(int width, int height, int dy) {
        if (width==64 && height==16)
            return new Tile(Key.key("ultitools",BASE+"u"+Math.floorDiv(dy,9)),PREFIX+"strip."+Math.floorMod(dy,9),
                    65*4,width,height);
        int index = Math.floorMod(dy,9)*25 + Integer.numberOfTrailingZeros(height)*5
                + Integer.numberOfTrailingZeros(width);
        return new Tile(Key.key("ultitools",BASE+"u"+Math.floorDiv(dy,9)),PREFIX+"u."+index,
                (width+1)*4,width,height);
    }

    private void writeUnder(Map<String,byte[]> files, Map<String,String> lang) {
        var shortStrokes = new ArrayList<String>();
        var fullWidth = new ArrayList<String>();
        var narrow = new ArrayList<String>();
        var wide = new ArrayList<String>();
        for (int offset=0; offset<9; offset++) {
            var line = new StringBuilder();
            for (int k=offset*25; k<(offset+1)*25; k++) {
                String glyph = Character.toString(0xe000+k);
                lang.put(PREFIX+"u."+k,glyph);
                if (k%25==24) lang.put(PREFIX+"strip."+offset,(glyph+"\uf800").repeat(3)+glyph);
                line.append(glyph);
            }
            var small = new StringBuilder();
            var large = new StringBuilder();
            for (int i=0; i<20; i++) {
                (i%5 == 4 ? large : small).append(line.charAt(i));
            }
            shortStrokes.add(small.toString());
            fullWidth.add(large.toString());
            narrow.add(line.substring(20,23));
            wide.add(line.substring(23));
        }
        for (int band=-1; band<=com.ultikits.ultitools.ui.layout.FormPage.CANVAS_HEIGHT/9; band++) {
            if (band==0) continue;
            var providers = new ArrayList<Object>();
            if (band<18) {
                providers.add(strokes("under",16,band,shortStrokes));
                providers.add(strokes("under16",16,band,fullWidth));
            }
            providers.add(strokes("narrow",24,band,narrow));
            providers.add(strokes("wide",24,band,wide));
            providers.add(new TreeMap<>(Map.of("type","space","advances",Map.of("\uf800",-1))));
            font(files,"u"+band,providers);
        }
    }

    private static Map<String,Object> strokes(String sheet,int height,int band,List<String> grid) {
        return new TreeMap<>(Map.of("type","bitmap","file","ultitools:"+BASE+sheet+".png",
                "height",height,"ascent",7-9*band,"chars",grid));
    }

    private void writeFont(Map<String,byte[]> files, Map<String,Integer> backs, int n) {
        var providers = new ArrayList<Object>();
        if (!backs.isEmpty()) providers.add(new TreeMap<>(Map.of("type","space","advances",backs)));
        for (var entry : sheets.entrySet()) {
            Sheet s = entry.getValue();
            if (n < 0 ? !raised(entry.getKey()) : n >= s.count) continue;
            if (s.ascent-n > s.height) throw new IllegalArgumentException(s.file);
            var rows = new ArrayList<String>();
            var row = new StringBuilder();
            for (String id : s.ids) {
                row.append(id.isEmpty() ? "\0" : glyphs.get(id));
                if (row.length() == s.cols) { rows.add(row.toString()); row.setLength(0); }
            }
            providers.add(new TreeMap<>(Map.of("type","bitmap","file","ultitools:"+BASE+s.file,
                    "height",s.height,"ascent",s.ascent-n,"chars",rows)));
        }
        font(files,"g"+n,providers);
    }
}
