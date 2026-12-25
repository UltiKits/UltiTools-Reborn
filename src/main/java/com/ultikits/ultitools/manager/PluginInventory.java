package com.ultikits.ultitools.manager;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.utils.CodeSourceLocations;
import com.ultikits.ultitools.utils.PluginYmlReader;
import io.papermc.paper.plugin.configuration.PluginMeta;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;
import org.yaml.snakeyaml.error.YAMLException;

/**
 * What {@code plugins.snapshot} says beyond the name and version of each loaded plugin: its authors, website and
 * dependencies, and the JARs in the plugin folder that did not load, with the reason when it can be told; internal,
 * not for module use.
 *
 * <p>Only public descriptor fields and file names are read, never a path. A Paper plugin's own interface leaves out
 * the dependencies declared with {@code join-classpath: false}, so those are read from its descriptor.</p>
 *
 * <p><b>Threads.</b> Every method runs on the main thread. The folder and the JARs are read on one daemon thread; a
 * descriptor is read again only when the size or modification time of its file changed.</p>
 *
 * @since 7.12.0
 */
final class PluginInventory implements AutoCloseable {

    /** How long a snapshot waits for the folder; after that it leaves without {@code notLoaded}. */
    static final long WAIT_MS = 10_000L;
    static final int MAX_NOT_LOADED = 200;
    /** The largest descriptor that is read. */
    static final int MAX_DESCRIPTOR_BYTES = 1 << 20;
    /** Room for the envelope around the payload. */
    static final int ENVELOPE_BYTES = 512;
    static final String LATE = "added or changed after the server started";

    private static final Logger LOGGER = Logger.getLogger(PluginInventory.class.getName());
    private static final int MAX_FILE_NAME = 255;
    private static final int MAX_NAME = 128;
    private static final int MAX_VERSION = 64;
    private static final int MAX_AUTHORS = 20;
    private static final int MAX_DEPENDENCIES = 50;
    private static final int MAX_WEBSITE = 512;
    private static final int MAX_MESSAGE = 300;
    private static final String UNKNOWN = "unknown";
    private static final String INVALID = "invalid_descriptor";
    private static final String DETAILS = "details";
    private static final String NOT_LOADED = "notLoaded";
    private static final Pattern WEBSITE = Pattern.compile("https?://[^\\u0000-\\u0020\\u007F]+");
    private static final Pattern PLUGIN_NAME = Pattern.compile("[A-Za-z0-9 _.-]+");

    /** A loaded plugin as the reading thread needs it; {@code paper} when its descriptor is a paper-plugin.yml. */
    private record Loaded(String name, Path file, boolean paper) { }

    private record Stamp(long size, long modified) { }

    private record Found(String fileName, Path file, Stamp stamp) { }

    /** A descriptor; {@code reason} is {@code null} when nothing in it keeps the plugin from loading. */
    private record Descriptor(String name, String version, String apiVersion, Set<String> depends,
                              Set<String> softDepends, String reason, String message) { }

    private record NotLoaded(String fileName, boolean late, Descriptor descriptor) { }

    /**
     * One reading. {@code notLoaded} is {@code null} when the folder could not be read; {@code paper} holds the
     * descriptors of the loaded Paper plugins by plugin name.
     */
    private record Reading(List<Loaded> loaded, List<NotLoaded> notLoaded, Map<String, Descriptor> paper) { }

    private final Supplier<Path> folder;
    private final Supplier<Plugin[]> plugins;
    private final Executor mainThread;
    private final Predicate<String> apiSupported;
    private final long waitMs;
    private final ExecutorService reader = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "UltiTools-PluginInventory");
        thread.setDaemon(true);
        return thread;
    });

    /** The files of the first listing. Reading thread only, like {@link #descriptors}. */
    private Map<Path, Stamp> atStart;
    private Map<Found, Descriptor> descriptors = Map.of();

    /** Main thread only, like the fields below. */
    private Reading reading = new Reading(null, null, Map.of());
    private CompletableFuture<Reading> running;
    private List<Loaded> runningFor;

    /** @param mainThread runs what follows a reading on the main thread */
    PluginInventory(Executor mainThread) {
        this(() -> Bukkit.getPluginsFolder().toPath(), () -> Bukkit.getPluginManager().getPlugins(), mainThread,
                PluginInventory::supportedByServer, WAIT_MS);
    }

    PluginInventory(Supplier<Path> folder, Supplier<Plugin[]> plugins, Executor mainThread,
                    Predicate<String> apiSupported, long waitMs) {
        this.folder = folder;
        this.plugins = plugins;
        this.waitMs = waitMs;
        this.mainThread = mainThread;
        this.apiSupported = apiSupported;
    }

    @SuppressWarnings("deprecation") // The only place the server says which api-version it accepts.
    private static boolean supportedByServer(String apiVersion) {
        try {
            return Bukkit.getUnsafe().isSupportedApiVersion(apiVersion);
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }

    /** Remembers which files the server started with, without opening any. */
    void serverStarted() {
        reader.execute(this::list);
    }

    /** @return whether the last reading was made for the plugins loaded now */
    boolean current() {
        return loaded().equals(reading.loaded());
    }

    /**
     * Reads the folder again and then runs {@code then} on the main thread, whether or not the reading worked.
     *
     * @param then what waits for the reading
     */
    void refresh(Runnable then) {
        List<Loaded> loaded = loaded();
        if (running == null || running.isDone() || !loaded.equals(runningFor)) {
            runningFor = loaded;
            try {
                running = CompletableFuture.supplyAsync(() -> read(loaded), reader);
            } catch (RejectedExecutionException closed) {
                running = CompletableFuture.failedFuture(closed);
            }
        }
        Reading unread = new Reading(loaded, null, Map.of());
        running.copy().completeOnTimeout(unread, waitMs, TimeUnit.MILLISECONDS)
                .whenComplete((result, failure) -> mainThread.execute(() -> {
                    if (failure != null) {
                        LOGGER.log(Level.WARNING, "UltiCloud: the plugin folder could not be compared with the loaded "
                                + "plugins (exception={0}).", failure.getClass().getName());
                    }
                    reading = result == null ? unread : result;
                    then.run();
                }));
    }

    /**
     * Adds {@code details} to each plugin of the payload and {@code notLoaded} beside them, from the last reading.
     * A payload that would not fit the frame loses all {@code details} first, then {@code notLoaded}.
     *
     * @param payload       a {@code plugins.snapshot} payload
     * @param maxFrameBytes the connection's frame limit
     */
    void describe(JsonObject payload, int maxFrameBytes) {
        Map<String, Plugin> live = new HashMap<>();
        Set<String> available = new HashSet<>();
        for (Plugin plugin : plugins.get()) {
            live.put(plugin.getName(), plugin);
            available.add(plugin.getName());
            available.addAll(plugin.getPluginMeta().getProvidedPlugins());
        }
        JsonArray entries = payload.getAsJsonArray("plugins");
        for (JsonElement entry : entries) {
            Plugin plugin = live.get(entry.getAsJsonObject().get("name").getAsString());
            if (plugin != null) {
                entry.getAsJsonObject().add(DETAILS, details(plugin, available));
            }
        }
        if (reading.notLoaded() != null) {
            payload.add(NOT_LOADED, notLoaded(live.keySet(), available));
        }
        int room = maxFrameBytes - ENVELOPE_BYTES;
        if (bytes(payload) > room) {
            entries.forEach(entry -> entry.getAsJsonObject().remove(DETAILS));
            if (bytes(payload) > room) {
                payload.remove(NOT_LOADED);
            }
        }
    }

    @Override
    public void close() {
        reader.shutdownNow();
    }

    private static int bytes(JsonObject payload) {
        return payload.toString().getBytes(StandardCharsets.UTF_8).length;
    }

    private List<Loaded> loaded() {
        List<Loaded> loaded = new ArrayList<>();
        for (Plugin plugin : plugins.get()) {
            loaded.add(new Loaded(plugin.getName(), fileOf(plugin),
                    !(plugin.getPluginMeta() instanceof PluginDescriptionFile)));
        }
        return loaded;
    }

    private static Path fileOf(Plugin plugin) {
        try {
            URL location = CodeSourceLocations.findOnSuperclassChain(plugin.getClass());
            return location == null ? null : CodeSourceLocations.toFile(location).toPath().toAbsolutePath();
        } catch (InvalidPathException | SecurityException unknown) {
            return null;
        }
    }

    private JsonObject details(Plugin plugin, Set<String> available) {
        PluginMeta meta = plugin.getPluginMeta();
        Descriptor descriptor = reading.paper().get(plugin.getName());
        boolean described = descriptor != null && descriptor.reason() == null;
        Collection<String> depends = described ? descriptor.depends() : meta.getPluginDependencies();
        JsonArray authors = new JsonArray();
        for (String author : meta.getAuthors() == null ? List.<String>of() : meta.getAuthors()) {
            String text = display(author, MAX_NAME);
            if (text != null && authors.size() < MAX_AUTHORS) {
                authors.add(text);
            }
        }
        String website = meta.getWebsite() == null ? "" : meta.getWebsite().trim();
        JsonObject details = new JsonObject();
        details.add("authors", authors);
        details.addProperty("website",
                website.length() <= MAX_WEBSITE && WEBSITE.matcher(website).matches() ? website : null);
        details.add("depends", names(depends));
        details.add("softDepends", names(described ? descriptor.softDepends() : meta.getPluginSoftDependencies()));
        details.add("missing", names(missing(depends, available)));
        return details;
    }

    private JsonArray notLoaded(Set<String> live, Set<String> available) {
        Set<String> withoutFile = new HashSet<>();
        for (Loaded plugin : reading.loaded()) {
            if (plugin.file() == null) {
                withoutFile.add(plugin.name());
            }
        }
        JsonArray entries = new JsonArray();
        for (NotLoaded jar : reading.notLoaded()) {
            Descriptor descriptor = jar.descriptor();
            // A plugin that does not say where it came from is taken to be the file with its name.
            if (entries.size() < MAX_NOT_LOADED && jar.fileName().length() <= MAX_FILE_NAME
                    && !withoutFile.contains(descriptor.name())) {
                entries.add(entry(jar, descriptor, live, available));
            }
        }
        return entries;
    }

    private JsonObject entry(NotLoaded jar, Descriptor descriptor, Set<String> live, Set<String> available) {
        String reason = UNKNOWN;
        String message = null;
        List<String> missing = List.of();
        if (jar.late()) {
            message = LATE;
        } else if (descriptor.reason() != null) {
            reason = descriptor.reason();
            message = descriptor.message();
        } else if (live.contains(descriptor.name())) {
            message = "a plugin with this name is loaded from another file";
        } else {
            missing = missing(descriptor.depends(), available);
            if (!missing.isEmpty()) {
                reason = "missing_dependency";
            } else if (descriptor.apiVersion() != null && !apiSupported.test(descriptor.apiVersion())) {
                reason = "api_version";
                message = "this server does not accept api-version " + descriptor.apiVersion();
            }
        }
        JsonObject entry = new JsonObject();
        entry.addProperty("file", jar.fileName());
        entry.addProperty("name", isName(descriptor.name()) ? descriptor.name() : null);
        entry.addProperty("version", display(descriptor.version(), MAX_VERSION));
        entry.addProperty("reason", reason);
        entry.add("missing", names(missing));
        entry.addProperty("message", display(message, MAX_MESSAGE));
        return entry;
    }

    private static List<String> missing(Collection<String> depends, Set<String> available) {
        return depends.stream().filter(name -> !available.contains(name)).toList();
    }

    private static JsonArray names(Collection<String> names) {
        JsonArray array = new JsonArray();
        names.stream().filter(PluginInventory::isName).limit(MAX_DEPENDENCIES).forEach(array::add);
        return array;
    }

    private static boolean isName(String name) {
        return name != null && !name.isBlank() && name.length() <= MAX_NAME;
    }

    private static String display(String text, int max) {
        return text == null || text.isBlank() ? null : AgentEventEncoders.cut(text.trim(), max);
    }

    // ---- the reading thread ----

    private Reading read(List<Loaded> loaded) {
        List<Found> files = list();
        Map<Found, Descriptor> known = new HashMap<>();
        Map<String, Descriptor> paper = new HashMap<>();
        Set<Path> loadedFiles = new HashSet<>();
        for (Loaded plugin : loaded) {
            Found file = plugin.file() == null ? null : find(plugin.file());
            if (file != null) {
                loadedFiles.add(file.file());
                // A file replaced since the start no longer describes the plugin that runs.
                Stamp first = atStart == null ? null : atStart.get(file.file());
                if (plugin.paper() && (first == null || first.equals(file.stamp()))) {
                    paper.put(plugin.name(), descriptor(file, known));
                }
            }
        }
        List<NotLoaded> notLoaded = files == null ? null : new ArrayList<>();
        for (Found file : files == null ? List.<Found>of() : files) {
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
            if (!loadedFiles.contains(file.file())) {
                notLoaded.add(new NotLoaded(file.fileName(), !file.stamp().equals(atStart.get(file.file())),
                        descriptor(file, known)));
            }
        }
        descriptors = known;
        return new Reading(loaded, notLoaded, paper);
    }

    /** @return the JARs directly in the folder by file name, or {@code null} when it cannot be read */
    private List<Found> list() {
        List<Found> files = new ArrayList<>();
        try (Stream<Path> entries = Files.list(folder.get())) {
            entries.filter(file -> file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
                    .filter(Files::isRegularFile).map(PluginInventory::find).filter(file -> file != null)
                    .sorted(Comparator.comparing(Found::fileName)).forEach(files::add);
        } catch (IOException | RuntimeException unreadable) {
            LOGGER.log(Level.FINE, "UltiCloud: the plugin folder cannot be listed (exception={0}).",
                    unreadable.getClass().getName());
            return null;
        }
        if (atStart == null) {
            atStart = new HashMap<>();
            files.forEach(file -> atStart.put(file.file(), file.stamp()));
        }
        return files;
    }

    private static Found find(Path file) {
        try {
            Path real = file.toRealPath();
            BasicFileAttributes attributes = Files.readAttributes(real, BasicFileAttributes.class);
            return new Found(file.getFileName().toString(), real,
                    new Stamp(attributes.size(), attributes.lastModifiedTime().toMillis()));
        } catch (IOException | SecurityException gone) {
            return null;
        }
    }

    private Descriptor descriptor(Found file, Map<Found, Descriptor> known) {
        Descriptor descriptor = descriptors.get(file);
        if (descriptor == null) {
            descriptor = open(file.file());
        }
        known.put(file, descriptor);
        return descriptor;
    }

    private static Descriptor open(Path file) {
        try (ZipFile jar = new ZipFile(file.toFile())) {
            // The order in which Paper looks for them.
            ZipEntry entry = jar.getEntry("paper-plugin.yml");
            boolean paper = entry != null;
            if (!paper) {
                entry = jar.getEntry("plugin.yml");
            }
            if (entry == null) {
                return unusable(INVALID, "the file has no paper-plugin.yml or plugin.yml");
            }
            byte[] text;
            try (InputStream in = jar.getInputStream(entry)) {
                text = in.readNBytes(MAX_DESCRIPTOR_BYTES + 1);
            }
            return text.length > MAX_DESCRIPTOR_BYTES ? unusable(UNKNOWN, entry.getName() + " is too large to read")
                    : parse(entry.getName(), paper, text);
        } catch (IOException | RuntimeException unreadable) {
            return unusable(UNKNOWN, "the file cannot be read as a JAR");
        }
    }

    private static Descriptor parse(String entry, boolean paper, byte[] text) throws IOException {
        YamlConfiguration yaml;
        try (InputStreamReader in = new InputStreamReader(new ByteArrayInputStream(text),
                StandardCharsets.UTF_8)) {
            yaml = PluginYmlReader.load(in);
        } catch (InvalidConfigurationException malformed) {
            return malformed.getCause() instanceof YAMLException ? unusable(INVALID, entry + " is not valid YAML")
                    : unusable(UNKNOWN, entry + " cannot be read");
        }
        String name = yaml.getString("name");
        Set<String> depends = new LinkedHashSet<>();
        Set<String> softDepends = new LinkedHashSet<>();
        String problem = null;
        for (String key : paper ? List.of("name", "main", "version", "api-version")
                : List.of("name", "main", "version")) {
            if (problem == null && yaml.getString(key) == null) {
                problem = entry + " has no " + key;
            }
        }
        if (problem == null && (!PLUGIN_NAME.matcher(name).matches() || !paper && name.indexOf(' ') >= 0)) {
            problem = entry + " has a name the server does not accept";
        }
        if (paper) {
            paperDependencies(yaml, depends, softDepends);
        } else {
            for (String key : List.of("depend", "softdepend")) {
                if (problem == null && yaml.isSet(key) && !yaml.isList(key)) {
                    problem = entry + " has a " + key + " that is not a list";
                }
                // As the server does: a space in a listed name stands for an underscore.
                yaml.getStringList(key).forEach(other ->
                        ("depend".equals(key) ? depends : softDepends).add(other.replace(' ', '_')));
            }
        }
        return new Descriptor(name, yaml.getString("version"), yaml.getString("api-version"), depends, softDepends,
                problem == null ? null : INVALID, problem);
    }

    /** Reads both forms: a section per phase, required unless said otherwise, and the older list, optional unless. */
    private static void paperDependencies(YamlConfiguration yaml, Set<String> depends, Set<String> softDepends) {
        ConfigurationSection phases = yaml.getConfigurationSection("dependencies");
        if (phases == null) {
            for (Map<?, ?> one : yaml.getMapList("dependencies")) {
                (Boolean.TRUE.equals(one.get("required")) ? depends : softDepends).add(String.valueOf(one.get("name")));
            }
        } else {
            for (String phase : List.of("server", "bootstrap")) {
                ConfigurationSection plugins = phases.getConfigurationSection(phase);
                for (String name : plugins == null ? Set.<String>of() : plugins.getKeys(false)) {
                    ConfigurationSection one = plugins.getConfigurationSection(name);
                    (one == null || one.getBoolean("required", true) ? depends : softDepends).add(name);
                }
            }
        }
        softDepends.removeAll(depends);
    }

    private static Descriptor unusable(String reason, String message) {
        return new Descriptor(null, null, null, Set.of(), Set.of(), reason, message);
    }
}
