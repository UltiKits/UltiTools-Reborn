package com.ultikits.ultitools.ui.dialog.panel;

import java.util.*;
import java.util.function.Consumer;
import net.kyori.adventure.text.format.TextColor;
import org.jetbrains.annotations.ApiStatus;

@ApiStatus.Internal
public record PanelTheme(Map<String, TextColor> colors) {
    private static final Map<String, Integer> DARK = Map.of(
            "panel", 0x172233, "border", 0x55cfc2, "text", 0xffffff, "secondary", 0xd0dbea,
            "default", 0x344966, "primary", 0x305ecc, "success", 0x17654f,
            "warning", 0x865118, "danger", 0x9e3547, "info", 0x226385);

    public PanelTheme { colors = Map.copyOf(colors); }

    public static PanelTheme read(Map<String, String> config, Consumer<String> warning) {
        var result = new TreeMap<String, TextColor>();
        new TreeMap<>(DARK).forEach((name, rgb) -> {
            String value = config.get(name);
            if (value != null && !value.matches("#[0-9a-fA-F]{6}")) {
                warning.accept("Invalid panel color " + name + ", expected #RRGGBB. Using default.");
                value = null;
            }
            result.put(name, value == null ? TextColor.color(rgb) : TextColor.fromHexString(value));
        });
        for (String name : result.keySet()) {
            if (Set.of("border", "text", "secondary").contains(name)) continue;
            for (String fg : List.of("text", "secondary")) {
                double ratio = luminance(result.get(name)) / luminance(result.get(fg));
                if (Math.max(ratio, 1/ratio) < 3)
                    warning.accept("Low contrast between " + fg + " and " + name);
            }
        }
        return new PanelTheme(result);
    }

    private static double luminance(TextColor c) {
        return .05 + .2126*linear(c.red()) + .7152*linear(c.green()) + .0722*linear(c.blue());
    }

    private static double linear(int channel) {
        double v = channel / 255.0;
        return v <= .04045 ? v/12.92 : Math.pow((v+.055)/1.055, 2.4);
    }
}
