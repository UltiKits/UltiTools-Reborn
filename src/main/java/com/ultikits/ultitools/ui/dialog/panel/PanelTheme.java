package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.ui.layout.Theme;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.ObjIntConsumer;
import java.util.function.ToIntFunction;
import net.kyori.adventure.text.format.TextColor;
import org.jetbrains.annotations.ApiStatus;

@ApiStatus.Internal
public record PanelTheme(Map<String, TextColor> colors, Theme components, boolean configured) {
    public PanelTheme(Map<String, TextColor> colors, Theme components) {
        this(colors, components, true);
    }

    Theme resolve(Theme declared) {
        return declared.resolve(configured ? components : null);
    }

    private record Channel(String key, String alias, ToIntFunction<Theme> get, ObjIntConsumer<Theme.Builder> set) {}
    private static final List<Channel> CHANNELS = List.of(
            new Channel("panel", null, Theme::background, Theme.Builder::background),
            new Channel("button", null, Theme::surface, Theme.Builder::surface),
            new Channel("border", "default", Theme::border, Theme.Builder::border),
            new Channel("text", null, Theme::text, Theme.Builder::text),
            new Channel("secondary", "detail", Theme::muted, Theme.Builder::muted),
            new Channel("primary", null, Theme::accent, Theme.Builder::accent),
            new Channel("success", null, Theme::success, Theme.Builder::success),
            new Channel("warning", "status", Theme::warning, Theme.Builder::warning),
            new Channel("danger", "danger-status", Theme::danger, Theme.Builder::danger),
            new Channel("info", null, Theme::info, Theme.Builder::info));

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

    /** @since 7.16.0 */
    @ApiStatus.Experimental
    public PanelTheme { colors = Map.copyOf(colors); }

    public Theme formTheme() {
        return components(colors).toBuilder().warning(colors.get("status").value())
                .danger(colors.get("danger-status").value()).build();
    }

    static PanelTheme from(Theme theme) {
        var palette = new HashMap<String, TextColor>();
        for (var channel : CHANNELS) {
            var color = TextColor.color(channel.get.applyAsInt(theme));
            palette.put(channel.key, color);
            if (channel.alias != null) palette.put(channel.alias, color);
        }
        palette.put("danger-button", palette.get("button"));
        return new PanelTheme(palette, theme);
    }

    private static Theme components(Map<String, TextColor> overrides) {
        if (overrides.isEmpty()) return Theme.LIGHT;
        var builder = Theme.DARK.toBuilder();
        for (var channel : CHANNELS) {
            var color = overrides.get(channel.key);
            if (color == null && channel.alias != null) color = overrides.get(channel.alias);
            if (color != null) channel.set.accept(builder, color.value());
        }
        return builder.build();
    }

    public static PanelTheme read(Map<String, String> config, Consumer<String> warning) {
        var result = new TreeMap<String, TextColor>();
        var overrides = new HashMap<String, TextColor>();
        new TreeMap<>(DARK).forEach((name, rgb) -> {
            String value = config.get(name);
            if (value != null && !value.matches("#[0-9a-fA-F]{6}")) {
                warning.accept("Invalid panel color " + name + ", expected #RRGGBB. Using default.");
                value = null;
            }
            if (value != null) overrides.put(name, TextColor.fromHexString(value));
            result.put(name, overrides.getOrDefault(name, TextColor.color(rgb)));
        });
        for (String background : List.of("panel", "button", "danger-button")) {
            var foregrounds = background.equals("panel") ? List.of("text", "secondary", "status", "danger-status")
                    : List.of("text", "detail");
            for (String foreground : foregrounds) {
                if (contrast(result.get(foreground), result.get(background), background.equals("panel")) < 3)
                    warning.accept("Low contrast between " + foreground + " and " + background);
            }
        }
        var theme = components(overrides);
        if (!overrides.isEmpty()) checkComponentContrast(from(theme).colors(), warning);
        return new PanelTheme(result, theme, !overrides.isEmpty());
    }

    private static void checkComponentContrast(Map<String, TextColor> palette, Consumer<String> warning) {
        for (String background : List.of("panel", "button")) {
            for (String foreground : List.of("text", "secondary", "primary", "success", "warning", "danger", "info")) {
                if (contrast(palette.get(foreground), palette.get(background), false) < 3)
                    warning.accept("Low contrast on component page between " + foreground + " and " + background);
            }
        }
    }

    /** Contrast of two opaque sRGB colors.
     * @since 7.15.0 */
    @ApiStatus.Internal
    public static double contrast(int foreground, int background) {
        return contrast(TextColor.color(foreground), TextColor.color(background), false);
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
