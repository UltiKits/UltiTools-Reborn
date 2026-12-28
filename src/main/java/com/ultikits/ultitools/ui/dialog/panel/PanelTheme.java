package com.ultikits.ultitools.ui.dialog.panel;

import java.util.*;
import java.util.function.Consumer;
import net.kyori.adventure.text.format.TextColor;
import org.jetbrains.annotations.ApiStatus;

@ApiStatus.Internal
public record PanelTheme(Map<String, TextColor> colors) {
    private static final Map<String, Integer> DARK = Map.ofEntries(
            Map.entry("panel", 0x10141c),
            Map.entry("border", 0x3c4658),
            Map.entry("text", 0xffffff),
            Map.entry("status", 0xffd666),
            Map.entry("danger-status", 0xff7078),
            Map.entry("secondary", 0xa8b4c6),
            Map.entry("detail", 0x9eaabc),
            Map.entry("button", 0x262c38),
            Map.entry("danger-button", 0x3a222a),
            Map.entry("default", 0x5c708c),
            Map.entry("primary", 0x4a86ff),
            Map.entry("success", 0x34be78),
            Map.entry("warning", 0xf0a532),
            Map.entry("danger", 0xeb4858),
            Map.entry("info", 0x3cb4d7));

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
        for (String background : List.of("panel", "button", "danger-button")) {
            var foregrounds = background.equals("panel") ? List.of("text", "secondary", "status", "danger-status")
                    : List.of("text", "detail");
            for (String foreground : foregrounds) {
                if (contrast(result.get(foreground), result.get(background), background.equals("panel")) < 3)
                    warning.accept("Low contrast between " + foreground + " and " + background);
            }
        }
        return new PanelTheme(result);
    }

    private static double contrast(TextColor foreground, TextColor background, boolean translucent) {
        double level = luminance(foreground);
        double low = luminance(translucent ? TextColor.lerp(228f/255, TextColor.color(0), background) : background);
        double high = luminance(translucent ? TextColor.lerp(228f/255, TextColor.color(0xffffff), background) : background);
        return Math.max(low/level, level/high);
    }

    private static double luminance(TextColor c) {
        return .05 + .2126*linear(c.red()) + .7152*linear(c.green()) + .0722*linear(c.blue());
    }

    private static double linear(int channel) {
        double v = channel / 255.0;
        return v <= .04045 ? v/12.92 : Math.pow((v+.055)/1.055, 2.4);
    }
}
