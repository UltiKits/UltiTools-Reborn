package com.ultikits.ultitools.ui.dialog.panel;

import java.net.URI;
import java.util.HashMap;
import java.util.Locale;
import java.util.function.Consumer;
import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;

/** Read-only snapshot. The release tag follows the asset, independently of the running plugin. */
record PanelSettings(String mode, @Nullable String url, PanelTheme theme, boolean animations) {
    private static final String RELEASE = "https://github.com/UltiKits/UltiTools-Reborn/releases/download/v7.15.0/";

    static PanelSettings read(ConfigurationSection config, String version, Consumer<String> warn) {
        Object root = config.get("dialog-panel");
        String mode = config.getString("dialog-panel.mode", "github").toLowerCase(Locale.ROOT);
        if (root != null && !(root instanceof ConfigurationSection)) {
            warn.accept("Invalid dialog-panel section. Using plain dialogs.");
            mode = "off";
        }
        String url = null;
        switch (mode) {
            case "github" -> {
                if (version.endsWith("-SNAPSHOT")) {
                    warn.accept("No GitHub panel pack on snapshot builds. Use custom or merged to test panels.");
                } else {
                    url = RELEASE + PanelPack.FILE_NAME;
                }
            }
            case "custom" -> {
                url = mirror(config.getString("dialog-panel.url", ""));
                if (url == null) warn.accept("Invalid dialog-panel.url. Provide an HTTP(S) link to the panel ZIP.");
            }
            case "merged", "off" -> { }
            case "false" -> mode = "off"; // YAML may interpret an unquoted off as false.
            default -> {
                warn.accept("Invalid dialog-panel.mode. Using plain dialogs.");
                mode = "off";
            }
        }
        String key = "dialog-panel.animations";
        if (config.contains(key) && !config.isBoolean(key))
            warn.accept("Invalid dialog-panel.animations. Use unquoted true or false. Defaulting to true.");
        return new PanelSettings(mode, url, readTheme(config, warn), config.getBoolean(key, true));
    }

    private static PanelTheme readTheme(ConfigurationSection config, Consumer<String> warn) {
        var colors = new HashMap<String, String>();
        Object overrides = config.get("dialog-panel.colors");
        if (overrides instanceof ConfigurationSection section) {
            section.getValues(false).forEach((key, value) -> colors.put(key, value instanceof String s ? s : ""));
        } else if (overrides != null) {
            warn.accept("Invalid dialog-panel.colors. Using default colors.");
        }
        PanelTheme theme = PanelTheme.read(colors, warn);
        for (String name : colors.keySet()) {
            if (!theme.colors().containsKey(name)) warn.accept("Unknown dialog-panel.colors." + name + ". Ignored.");
        }
        return theme;
    }

    private static @Nullable String mirror(String address) {
        try {
            URI uri = URI.create(address);
            String ascii = uri.toASCIIString();
            if (uri.getHost() != null && uri.getRawUserInfo() == null && uri.getPort() <= 65535
                    && ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    && ascii.length() <= 32767) return ascii;
        } catch (IllegalArgumentException invalid) {
            // The exception includes the operator's URL. Only report the key.
        }
        return null;
    }
}
