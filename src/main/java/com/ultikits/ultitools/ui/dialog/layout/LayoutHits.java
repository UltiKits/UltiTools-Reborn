package com.ultikits.ultitools.ui.dialog.layout;

import com.ultikits.ultitools.ui.layout.*;
import com.ultikits.ultitools.ui.layout.DrawCommand.Hit;
import java.security.SecureRandom;
import java.util.*;
import net.kyori.adventure.key.Key;
import org.jetbrains.annotations.ApiStatus;

import static com.ultikits.ultitools.ui.Layout.*;

/** Immutable lookup for one frame. Only the visible parts of hits have wire names. */
@ApiStatus.Internal
public record LayoutHits(Map<Hit,List<Rect>> regions, Map<String,Integer> actions, Map<Integer,String> tokens,
                         Map<String,List<Rect>> positions, Set<Integer> stable, int rows, int shift) {
    public static final Key KEY = Key.key("ultitools:layout");
    private static final SecureRandom RANDOM = new SecureRandom();

    public static LayoutHits of(Drawing<?> drawing, int rows, LayoutHits previous) {
        var hits = drawing.commands().stream().filter(Hit.class::isInstance).map(Hit.class::cast).toList();
        var counts = new HashMap<String,Integer>();
        var grid = new Hit[CONTENT_HEIGHT][CONTENT_WIDTH];
        var occupied = new BitSet(CONTENT_HEIGHT * CONTENT_WIDTH);
        for (var hit : hits.reversed()) {
            var r = hit.rect();
            Objects.checkFromIndexSize(r.x(), r.width(), CONTENT_WIDTH);
            Objects.checkFromIndexSize(r.y(), r.height(), CONTENT_HEIGHT);
            if (hit.actionId() != null) Objects.checkIndex(hit.actionId(), drawing.actions().size());
            counts.merge(hit.key(), 1, Integer::sum);
            for (int y = r.y(); y < r.y()+r.height(); y++) {
                int base = y*CONTENT_WIDTH;
                for (int i = occupied.nextClearBit(base+r.x()); i < base+r.x()+r.width(); i = occupied.nextClearBit(i+1)) {
                    grid[y][i-base] = hit;
                    occupied.set(i);
                }
            }
        }
        var regions = split(grid);
        int shift = regions.values().stream().flatMap(List::stream)
                .anyMatch(r -> r.y()+Integer.highestOneBit(r.height()) < 7) ? 6 : 0;
        rows = Math.max(2,Math.max(rows,Math.ceilDiv(drawing.height()+shift,9)));
        var actions = new HashMap<String,Integer>();
        var tokens = new HashMap<Integer,String>();
        var positions = new HashMap<String,List<Rect>>();
        var stable = new HashSet<Integer>();
        byte[] nonce = new byte[16];
        RANDOM.nextBytes(nonce);
        String prefix = "1." + Base64.getUrlEncoder().withoutPadding().encodeToString(nonce) + ".";
        for (var hit : regions.keySet()) {
            if (hit.actionId() == null) continue;
            String token = prefix + actions.size();
            actions.put(token, hit.actionId());
            tokens.put(hit.actionId(), token);
            String key = hit.key();
            if (key == null || key.isBlank() || counts.get(key) != 1) continue;
            var area = regions.get(hit);
            positions.put(key, area);
            if (previous != null && previous.rows == rows && previous.shift == shift
                    && area.equals(previous.positions.get(key))) stable.add(hit.actionId());
        }
        return new LayoutHits(Map.copyOf(regions), Map.copyOf(actions), Map.copyOf(tokens),
                Map.copyOf(positions), Set.copyOf(stable), rows, shift);
    }

    private static Map<Hit,List<Rect>> split(Hit[][] grid) {
        var regions = new LinkedHashMap<Hit,List<Rect>>();
        int[] indexes = new int[CONTENT_WIDTH];
        Arrays.fill(indexes, -1);
        for (int y = 0; y < grid.length; y++) {
            for (int left = 0, end; left < CONTENT_WIDTH; left = end) {
                Hit hit = grid[y][left];
                end = left+1;
                while (end < CONTENT_WIDTH && grid[y][end] == hit) end++;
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
