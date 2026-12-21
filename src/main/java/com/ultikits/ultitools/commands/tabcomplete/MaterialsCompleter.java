package com.ultikits.ultitools.commands.tabcomplete;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import org.bukkit.Material;

/**
 * Completer that suggests Minecraft material names.
 *
 * @author wisdomme
 * @version 1.0.0
 * @since 6.2.0
 */
public class MaterialsCompleter implements TabCompleter {
    
    private final boolean blocksOnly;
    private final boolean itemsOnly;
    // Built lazily after the server registry is available. Only enum names are retained.
    private volatile List<String> index;
    /**
     * Creates a completer that suggests all materials.
     */
    public MaterialsCompleter() {
        this(false, false);
    }
    
    /**
     * Creates a completer with filtering options.
     *
     * @param blocksOnly only suggest block materials
     * @param itemsOnly  only suggest item materials (ignored if blocksOnly is true)
     */
    public MaterialsCompleter(boolean blocksOnly, boolean itemsOnly) {
        this.blocksOnly = blocksOnly;
        this.itemsOnly = itemsOnly;
    }
    
    @Override
    public List<String> complete(TabCompletionContext context) {
        Locale locale = Locale.getDefault();
        String input = context.getCurrentInput().toLowerCase(locale);
        // Search in enum order: '_' sorts after upper-case letters but before lower-case ones.
        String prefix = input.toUpperCase(Locale.ROOT);
        if (!prefix.toLowerCase(locale).equals(input)) return new ArrayList<>();
        List<String> names = index;
        if (names == null) {
            names = buildIndex();
            index = names;
        }
        int start = Collections.binarySearch(names, prefix);
        if (start < 0) start = -start - 1;
        int end = start;
        while (end < names.size() && names.get(end).startsWith(prefix)) end++;
        return new ArrayList<>(names.subList(start, end));
    }

    private List<String> buildIndex() {
        List<String> names = new ArrayList<>();
        for (Material material : Material.values()) {
            if (material.name().startsWith("LEGACY_")) continue;
            if (blocksOnly && !material.isBlock()) continue;
            if (!blocksOnly && itemsOnly && !material.isItem()) continue;
            names.add(material.name());
        }
        Collections.sort(names);
        return List.copyOf(names);
    }

    /**
     * Creates a completer for block materials only.
     *
     * @return a blocks-only completer
     */
    public static MaterialsCompleter blocksOnly() {
        return new MaterialsCompleter(true, false);
    }
    
    /**
     * Creates a completer for item materials only.
     *
     * @return an items-only completer
     */
    public static MaterialsCompleter itemsOnly() {
        return new MaterialsCompleter(false, true);
    }
}
