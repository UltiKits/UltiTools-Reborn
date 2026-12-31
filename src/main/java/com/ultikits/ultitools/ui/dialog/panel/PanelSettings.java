package com.ultikits.ultitools.ui.dialog.panel;

import java.net.URI;
import java.util.HashMap;
import java.util.Locale;
import java.util.function.Consumer;
import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;

/** Read-only snapshot. The release tag follows the asset, independently of the running plugin. */
record PanelSettings(String mode, @Nullable String url, PanelTheme theme, boolean animations) {
    static final String NO_RELEASE = "No GitHub panel pack on snapshot builds. Set dialog-panel.url or use merged.";
    static final String RELEASE = "https://github.com/UltiKits/UltiTools-Reborn/releases/download/v7.16.0/";

    static PanelSettings read(ConfigurationSection config, String version, Consumer<String> warn) {
        return read(config,version,warn,false);
    }

    static PanelSettings read(ConfigurationSection config, String version, Consumer<String> warn, boolean local) {
        Object root = config.get("dialog-panel");
        var pack = new Pack("off", null);
        if (root != null && !(root instanceof ConfigurationSection)) {
            warn.accept("Invalid dialog-panel section. Using plain dialogs.");
        } else {
            pack = Pack.read(config, version, false, warn, local);
        }
        String key = "dialog-panel.animations";
        if (config.contains(key) && !config.isBoolean(key))
            warn.accept("Invalid dialog-panel.animations. Use unquoted true or false. Defaulting to true.");
        return new PanelSettings(pack.mode(), pack.url(), readTheme(config, warn), config.getBoolean(key, true));
    }

    static boolean selfHost(ConfigurationSection config, Consumer<String> warn) {
        if (config.contains("dialog-panel") && !config.isConfigurationSection("dialog-panel")) return false;
        Object value = config.get("dialog-panel.self-host",true);
        if (value instanceof Boolean flag) return flag;
        if (value instanceof String text) {
            if ("off".equalsIgnoreCase(text) || "false".equalsIgnoreCase(text)) return false;
            if ("on".equalsIgnoreCase(text) || "true".equalsIgnoreCase(text)) return true;
        }
        warn.accept("Invalid dialog-panel.self-host. Use true, false, on or off. Defaulting to true.");
        return true;
    }

    record Pack(String mode, @Nullable String url) {
        static Pack read(ConfigurationSection config, String version, boolean controls, Consumer<String> warn, boolean local) {
            String key = controls ? "dialog-panel.controls" : "dialog-panel.mode";
            Object value = config.get(key, "auto");
            // YAML reads unquoted on and off as booleans.
            String mode = value instanceof Boolean flag ? (flag ? "on" : "off")
                    : String.valueOf(value).toLowerCase(Locale.ROOT);
            if ("off".equals(mode) || "merged".equals(mode)) return new Pack(mode, null);
            if (!"auto".equals(mode) && !(controls && "on".equals(mode))) {
                warn.accept("Invalid " + key + ". Using off.");
                return new Pack("off", null);
            }
            return resolve(config, version, controls, warn, mode, local);
        }

        private static Pack resolve(ConfigurationSection config, String version, boolean controls,
                                    Consumer<String> warn, String mode, boolean local) {
            String urlKey = controls ? "dialog-panel.controls-url" : "dialog-panel.url";
            String official = controls ? ControlDelivery.URL : RELEASE + PanelPack.FILE_NAME;
            String address = config.getString(urlKey, "");
            // An empty source selects a per-connection URL. Null disables delivery.
            if (address.isEmpty() && local) return new Pack(mode, "");
            String url = address.isEmpty() ? official : mirror(address);
            if (url == null) {
                warn.accept("Invalid " + urlKey + ". Provide an HTTP(S) link to the matching ZIP.");
                return new Pack("off", null);
            }
            if (official.equals(url) && version.endsWith("-SNAPSHOT")) {
                if (!controls) warn.accept(NO_RELEASE);
                return new Pack(mode, null);
            }
            return new Pack(mode, url);
        }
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

    static @Nullable String mirror(String address) {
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
