package com.ultikits.ultitools.config;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.context.PluginCodeSource;
import com.ultikits.ultitools.text.internal.ModuleTexts;
import org.jetbrains.annotations.ApiStatus;

import java.io.File;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

/** Configuration capabilities of one host. Registries compare its token by identity, not by name. */
@ApiStatus.Internal
public final class ConfigOwner {
    private final Object key;
    private final String kindLabel;
    private final Supplier<String> name;
    private final Supplier<File> configFolder;
    private final Supplier<Optional<ModuleTexts>> texts;
    private final ClassLoader classLoader;
    private final Supplier<PluginCodeSource> codeSource;
    private final Function<String, File> configFile;

    private ConfigOwner(Object key, String kindLabel, Supplier<String> name, Supplier<File> configFolder,
            Supplier<Optional<ModuleTexts>> texts, ClassLoader classLoader, Supplier<PluginCodeSource> codeSource,
            Function<String, File> configFile) {
        this.key = Objects.requireNonNull(key, "owner token");
        this.kindLabel = kindLabel;
        this.name = name;
        this.configFolder = configFolder;
        this.texts = texts;
        this.classLoader = classLoader;
        this.codeSource = codeSource;
        this.configFile = configFile;
    }

    /** Adapts a module without changing its legacy file resolution or the lifetime of its text catalogue. */
    public static ConfigOwner forModule(UltiToolsPlugin module, Function<String, File> configFile) {
        Class<?> source = module.getClass();
        return new ConfigOwner(module, "module", module::getPluginName, () -> {
            String path = module.getResourceFolderPath();
            return path == null ? null : new File(path);
        }, module::moduleTexts, source.getClassLoader(), () -> PluginCodeSource.resolve(source), configFile);
    }

    /** Builds a view over the host's existing token and configuration directory. Does not attach the host. */
    public static ConfigOwner forPlugin(Object token, String name, File folder, Supplier<Optional<ModuleTexts>> texts,
            ClassLoader loader, PluginCodeSource source) {
        return new ConfigOwner(token, "plugin", () -> name, () -> folder, texts, loader, () -> source,
                path -> new File(folder, path));
    }

    public Object key() { return key; }

    public String name() { return name.get(); }

    public String kindLabel() { return kindLabel; }

    public File configFolder() { return configFolder.get(); }

    public Optional<ModuleTexts> texts() { return texts.get(); }

    public ClassLoader classLoader() { return classLoader; }

    public PluginCodeSource codeSource() { return codeSource.get(); }

    public File configFile(String path) { return configFile.apply(path); }

    public String diagnosticLabel() {
        return Character.toUpperCase(kindLabel.charAt(0)) + kindLabel.substring(1) + " '" + name() + "'";
    }
}
