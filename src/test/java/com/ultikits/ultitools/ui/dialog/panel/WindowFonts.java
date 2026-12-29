package com.ultikits.ultitools.ui.dialog.panel;

import com.google.gson.JsonParser;
import com.ultikits.ultitools.ui.dialog.layout.LayoutFonts;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class WindowFonts {
    private static final Key DEFAULT = Key.key("minecraft:default");
    private static final Set<Key> TEXT = textFonts();

    private WindowFonts() {}

    private static Set<Key> textFonts() {
        var files = new HashMap<String,byte[]>();
        var compressed = LayoutFonts.write(files);
        var keys = new HashSet<>(Set.of(DEFAULT));
        String root = "assets/ultitools/font/";
        for (String file : files.keySet()) {
            if (!file.startsWith(root) || !file.endsWith(".json") || compressed.contains(file)) continue;
            var json = JsonParser.parseString(new String(files.get(file),StandardCharsets.UTF_8)).getAsJsonObject();
            for (var element : json.getAsJsonArray("providers")) {
                var provider = element.getAsJsonObject();
                String type = provider.get("type").getAsString();
                if (type.equals("ttf") || type.equals("reference") && provider.get("id").getAsString().startsWith("minecraft:include/"))
                    keys.add(Key.key("ultitools",file.substring(root.length(),file.length()-5)));
            }
        }
        return keys;
    }

    static void check(Component component) { check(component,DEFAULT); }

    private static void check(Component component, Key parent) {
        var font = component.font()==null ? parent : component.font();
        if (component instanceof TextComponent text && !text.content().isBlank())
            assertTrue(TEXT.contains(font), () -> text.content()+" uses "+font);
        for (var child : component.children()) check(child,font);
    }
}
