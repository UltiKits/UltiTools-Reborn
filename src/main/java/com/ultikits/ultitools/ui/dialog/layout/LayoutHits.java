package com.ultikits.ultitools.ui.dialog.layout;

import com.ultikits.ultitools.ui.layout.*;
import com.ultikits.ultitools.ui.layout.DrawCommand.Hit;
import com.ultikits.ultitools.ui.layout.DrawCommand.Icon;
import com.ultikits.ultitools.ui.UiIcon;
import java.security.SecureRandom;
import java.util.*;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.api.BinaryTagHolder;
import org.jetbrains.annotations.ApiStatus;

import static com.ultikits.ultitools.ui.Layout.*;

/** Immutable lookup for one frame. Only the visible parts of hits have wire names. */
@ApiStatus.Internal
public record LayoutHits(Map<Hit,List<Rect>> regions, Map<String,Integer> actions, Map<Integer,String> tokens,
                         Map<String,List<Rect>> positions, Set<Integer> stable, int rows, int shift, boolean form) {
    // 26.3 pins a panel at y=33+30 when 9px rows, 8px padding, a 10px gap and 1px veil fit above the Leave footer.
    private static final int FIXED_TOP_ROWS = (240 - (33 + 30) - 33 - 8 - 10 - 1) / 9;

    public LayoutHits(Map<Hit,List<Rect>> regions, Map<String,Integer> actions, Map<Integer,String> tokens,
                      Map<String,List<Rect>> positions, Set<Integer> stable, int rows, int shift) {
        this(regions, actions, tokens, positions, stable, rows, shift, false);
    }

    public static final Key KEY = Key.key("ultitools:layout");
    private static final SecureRandom RANDOM = new SecureRandom();

    /** A fresh wire name, independent of the viewer, action and input values. */
    public static String nonce() {
        byte[] nonce = new byte[16];
        RANDOM.nextBytes(nonce);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(nonce);
    }

    /** Only server-generated URL-safe tokens and numeric suffixes are encoded here. */
    public static BinaryTagHolder payload(String token) {
        return BinaryTagHolder.binaryTagHolder("{u:\"" + token + "\"}");
    }

    public static LayoutHits of(Drawing<?> drawing, int minimumRows, LayoutHits previous) {
        return of(drawing,minimumRows,previous,LayoutSprites.INSTANCE);
    }

    static LayoutHits of(Drawing<?> drawing, int minimumRows, LayoutHits previous, LayoutSprites sprites) {
        var hits = drawing.commands().stream().filter(Hit.class::isInstance).map(Hit.class::cast).toList();
        var counts = new HashMap<String,Integer>();
        var regions = visible(drawing,hits,counts);
        boolean form = drawing.commands().stream().anyMatch(DrawCommand.NativeControl.class::isInstance);
        int shift = form ? 0 : alignment(drawing,regions);
        int rows = Math.max(2,Math.max(minimumRows,Math.ceilDiv(drawing.height()+shift,9)));
        if (!form) shift = fitTopSprites(drawing,sprites,shift,rows);
        var actions = new HashMap<String,Integer>();
        var tokens = new HashMap<Integer,String>();
        var positions = new HashMap<String,List<Rect>>();
        var stable = new HashSet<Integer>();
        // Match by key, never by action index. A new drawing can number its actions differently.
        var prior = previousTokens(previous, rows, shift, form);
        String prefix = "1." + nonce() + ".";
        for (var hit : regions.keySet()) {
            if (hit.actionId() == null) continue;
            String token = prefix + actions.size();
            String key = hit.key();
            if (key != null && !key.isBlank() && counts.get(key) == 1) {
                var area = regions.get(hit);
                positions.put(key, area);
                if (prior.containsKey(key) && area.equals(previous.positions.get(key))) {
                    token = prior.get(key);
                    stable.add(hit.actionId());
                }
            }
            actions.put(token, hit.actionId());
            tokens.put(hit.actionId(), token);
        }
        return new LayoutHits(Map.copyOf(regions), Map.copyOf(actions), Map.copyOf(tokens),
                Map.copyOf(positions), Set.copyOf(stable), rows, shift, form);
    }

    private boolean sameOrigin(int nextRows, int nextShift, boolean nextForm) {
        if (shift != nextShift) return false;
        return rows == nextRows || (!form && !nextForm && Math.max(rows, nextRows) <= FIXED_TOP_ROWS);
    }

    private static Map<String,String> previousTokens(LayoutHits previous, int rows, int shift, boolean form) {
        var prior = new HashMap<String,String>();
        if (previous != null && previous.sameOrigin(rows, shift, form)) {
            for (var hit : previous.regions.keySet()) {
                if (hit.key() != null && previous.positions.containsKey(hit.key()))
                    prior.put(hit.key(), previous.tokens.get(hit.actionId()));
            }
        }
        return prior;
    }

    private static Map<Hit,List<Rect>> visible(Drawing<?> drawing, List<Hit> hits, Map<String,Integer> counts) {
        // Native message actions live outside the plate. Most message pages have no hover regions.
        if (hits.isEmpty()) return Map.of();
        var grid = new Hit[contentHeight()][contentWidth()];
        var occupied = new BitSet(contentHeight() * contentWidth());
        for (var hit : hits.reversed()) {
            var r = hit.rect();
            Objects.checkFromIndexSize(r.x(), r.width(), contentWidth());
            Objects.checkFromIndexSize(r.y(), r.height(), contentHeight());
            if (hit.actionId() != null) Objects.checkIndex(hit.actionId(), drawing.actions().size());
            counts.merge(hit.key(), 1, Integer::sum);
            for (int y = r.y(); y < r.y()+r.height(); y++) {
                int base = y*contentWidth();
                for (int i = occupied.nextClearBit(base+r.x()); i < base+r.x()+r.width(); i = occupied.nextClearBit(i+1)) {
                    grid[y][i-base] = hit;
                    occupied.set(i);
                }
            }
        }
        var regions = split(grid);
        // If a spare row is unavailable, extend a short first strip only through empty cells.
        if (drawing.height()+9>contentHeight()) {
            regions.replaceAll((hit, parts) -> parts.stream().map(r -> extend(grid,r)).toList());
            omitShortDismissStrip(hits, regions);
        }
        return regions;
    }

    // LayoutEngine emits the outside action immediately before the popup's actionless, hintless blocker.
    // Drop the strip after occlusion so no underlying target can reclaim those pixels.
    private static void omitShortDismissStrip(List<Hit> hits, Map<Hit,List<Rect>> regions) {
        for (int i=1; i<hits.size(); i++) {
            var blocker = hits.get(i);
            if (blocker.actionId()!=null || blocker.hint()!=null) continue;
            regions.computeIfPresent(hits.get(i-1), (ignored, parts) -> {
                var kept = parts.stream()
                        .filter(r -> r.y()!=0 || r.height()!=blocker.rect().y() || !tooShort(r)).toList();
                return kept.isEmpty() ? null : kept;
            });
        }
    }

    private static boolean tooShort(Rect r) {
        return r.y()+Integer.highestOneBit(r.height()) < 7;
    }

    private static Rect extend(Hit[][] grid, Rect r) {
        if (!tooShort(r)) return r;
        for (int y=r.y()+r.height(); y<r.y()+8; y++) {
            for (int x=r.x(); x<r.x()+r.width(); x++) if (grid[y][x]!=null) return r;
        }
        return new Rect(r.x(),r.y(),r.width(),8);
    }

    // The client paints an eight-pixel object one pixel above the start of its text row.
    static int objectRow(int y) { return (y+5)/9; }

    // Row zero has no predecessor. Only use spare space in the already selected rows.
    private static int fitTopSprites(Drawing<?> drawing, LayoutSprites sprites, int shift, int rows) {
        int first = shift;
        for (var c : drawing.commands()) if (c instanceof DrawCommand.Sprite s && s.rect().y()<7)
            first = Math.max(first,sprites.firstOffset(s.id())-s.rect().y());
        if (first == shift) return shift;
        int spare = Math.min(rows*9,contentHeight())-drawing.height();
        for (int candidate=first; candidate<=Math.min(spare,shift+9); candidate++) {
            if (preservesIcons(drawing,shift,candidate)) return candidate;
        }
        return shift; // The renderer reports the unsupported offset with the sprite ID.
    }

    private static boolean preservesIcons(Drawing<?> drawing, int shift, int candidate) {
        for (var c : drawing.commands()) if (c instanceof Icon icon) {
            if (iconError(icon,candidate)>iconError(icon,shift)) return false;
        }
        return true;
    }

    private static OptionalInt itemOffset(Icon icon, int dy) {
        if (icon.size()!=16 || !(icon.icon() instanceof UiIcon.Item item)) return OptionalInt.empty();
        return LayoutSprites.INSTANCE.itemOffset(item.material().name().toLowerCase(Locale.ROOT),dy);
    }

    private static int iconError(Icon icon, int shift) {
        int y = icon.y()+shift;
        var offset = itemOffset(icon,y%9);
        if (offset.isPresent()) return Math.abs(offset.getAsInt()-y%9);
        y += (icon.size()-8)/2;
        return Math.abs(objectRow(y)*9-1-y);
    }

    private static int alignment(Drawing<?> drawing, Map<Hit,List<Rect>> regions) {
        int base = 0;
        int height = drawing.height();
        for (var parts : regions.values()) for (var r : parts) {
            if (tooShort(r)) base = 9;
            height = Math.max(height,r.y()+r.height());
        }
        int[] costs = new int[9];
        for (var c : drawing.commands()) if (c instanceof Icon i) {
            if (itemOffset(i,0).isPresent()) continue;
            for (int delta=0; delta<9; delta++) {
                int y = i.y()+(i.size()-8)/2+delta;
                costs[delta] += Math.abs(objectRow(y)*9-1-y);
            }
        }
        int best = 0;
        for (int delta=1; delta<9 && height+base+delta<=contentHeight(); delta++)
            if (costs[delta] < costs[best]) best = delta;
        return base+best;
    }

    private static Map<Hit,List<Rect>> split(Hit[][] grid) {
        var regions = new LinkedHashMap<Hit,List<Rect>>();
        int[] indexes = new int[contentWidth()];
        Arrays.fill(indexes, -1);
        for (int y = 0; y < grid.length; y++) {
            for (int left = 0, end; left < contentWidth(); left = end) {
                Hit hit = grid[y][left];
                end = left+1;
                while (end < contentWidth() && grid[y][end] == hit) end++;
                if (hit == null || hit.actionId() == null && hit.hint() == null) continue;
                var parts = regions.computeIfAbsent(hit, ignored -> new ArrayList<>());
                int i = indexes[left];
                if (y > 0 && grid[y-1][left] == hit && i >= 0 && i < parts.size()) {
                    Rect prev = parts.get(i);
                    if (prev.x() == left && prev.width() == end-left && prev.y()+prev.height() == y) {
                        parts.set(i, new Rect(left, prev.y(), end-left, prev.height()+1));
                        continue;
                    }
                }
                indexes[left] = parts.size();
                parts.add(new Rect(left, y, end-left, 1));
            }
        }
        regions.replaceAll((hit, area) -> List.copyOf(area));
        return regions;
    }
}
