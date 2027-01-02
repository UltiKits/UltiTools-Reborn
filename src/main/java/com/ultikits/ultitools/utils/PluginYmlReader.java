package com.ultikits.ultitools.utils;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.compat.ScopedValue;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.net.JarURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.CollectionNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;
import org.yaml.snakeyaml.nodes.Tag;

/**
 * Reads a module's own {@code plugin.yml} from its code source or matching resource directory, given only a
 * bare {@code Class<?>} - before any {@code UltiToolsPlugin} instance exists (D-12). This is the
 * third place in the codebase that would otherwise open a JAR to read {@code plugin.yml};
 * extracting it once here is the point.
 * <p>
 * Every failure path - null code source, a directory code source with no {@code plugin.yml}
 * (the common case for test/dev classpaths), a missing JAR entry, an unreadable archive, or
 * malformed YAML - returns {@link PluginYmlInfo#EMPTY} rather than throwing, logging at most one
 * WARNING. This class runs once per plugin class during dependency-graph construction, and a
 * single bad archive must not take the whole graph down (T-04-20).
 *
 * @author wisdomme
 * @since 6.3.0
 */
public final class PluginYmlReader {

    private static final Logger LOGGER = Logger.getLogger(PluginYmlReader.class.getName());
    private static final String PLUGIN_YML_ENTRY = "plugin.yml";
    private static final String SELF_REFERENCE = "an anchor refers to itself";
    /**
     * The most values a descriptor may hold with its anchors written out. The largest one found among 615 published
     * plugin and module JARs, EssentialsX 2.22.0 with 67 KB of commands and permissions, holds 3,718.
     */
    static final int MAX_VALUES = 100_000;
    private static final String TOO_MANY_VALUES =
            "its anchors repeat too much: written out, it holds more than " + MAX_VALUES + " values";
    private static final int TEXT_PER_VALUE = 64;
    private static final long WALKING = -1L;

    private PluginYmlReader() {
        // Utility class - not instantiable.
    }

    /**
     * Reuses admission metadata only while sorting and registering this start's modules.
     * A replacement or a later direct registration must read its own descriptor, even at
     * the same path. No module class or loader is retained by the scope.
     */
    @ApiStatus.Internal
    public static final class Startup {
        private static final ScopedValue<Map<Path, PluginYmlInfo>> DESCRIPTORS = ScopedValue.newInstance();

        private Startup() {
        }

        public static void run(Map<Path, PluginYmlInfo> descriptors, Runnable registration) {
            ScopedValue.where(DESCRIPTORS, Map.copyOf(descriptors)).run(registration);
        }

        private static @Nullable PluginYmlInfo lookup(Class<?> type) {
            if (!DESCRIPTORS.isBound()) {
                return null;
            }
            CodeSource source = type.getProtectionDomain().getCodeSource();
            if (source == null || source.getLocation() == null) {
                return null;
            }
            File file = CodeSourceLocations.toFile(source.getLocation());
            return DESCRIPTORS.get().get(file.toPath().toAbsolutePath().normalize());
        }

        public static PluginYmlInfo read(Class<?> type) {
            PluginYmlInfo admitted = lookup(type);
            return admitted != null ? admitted : PluginYmlReader.read(type);
        }

        public static PluginYmlInfo read(File jar) {
            PluginYmlInfo admitted = DESCRIPTORS.isBound()
                    ? DESCRIPTORS.get().get(jar.toPath().toAbsolutePath().normalize()) : null;
            return admitted != null ? admitted : readFromJarFile(jar);
        }

        /** A private copy for the module constructor. Direct registrations keep their own resource lookup. */
        public static @Nullable YamlConfiguration configuration(Class<?> type) {
            PluginYmlInfo info = lookup(type);
            if (info == null) {
                return null;
            }
            YamlConfiguration copy = new YamlConfiguration();
            copy.set("name", info.name);
            copy.set("main", info.main);
            copy.set("version", info.version);
            copy.set("api-version", info.apiVersion);
            copy.set("loadAfter", info.loadAfter);
            copy.set("authors", info.authors);
            copy.set("identify-string", info.identifyString);
            copy.set("source-language", info.sourceLanguage);
            return copy;
        }
    }

    /**
     * Reads {@code plugin.yml} for the given class's own code source or matching module resource directory.
     *
     * @param pluginClass the class whose containing JAR (or classes directory) should be read;
     *                    may be {@code null}
     * @return the module's declared name and {@code loadAfter} list, or {@link PluginYmlInfo#EMPTY}
     *         on any failure path
     * @since 6.3.0
     */
    public static PluginYmlInfo read(Class<?> pluginClass) {
        if (pluginClass == null) {
            return PluginYmlInfo.EMPTY;
        }
        try {
            CodeSource src = pluginClass.getProtectionDomain().getCodeSource();
            if (src == null || src.getLocation() == null) {
                return PluginYmlInfo.EMPTY;
            }
            URL location = src.getLocation();
            File locationFile = CodeSourceLocations.toFile(location);
            if (locationFile != null && locationFile.isDirectory()) {
                Path classes = locationFile.toPath();
                Path descriptor = UltiToolsPlugin.class.isAssignableFrom(pluginClass)
                        ? DirectoryModuleDescriptor.find(pluginClass, classes) : classes.resolve(PLUGIN_YML_ENTRY);
                return readDirectoryDescriptor(descriptor);
            }
            String moduleJar = locationFile != null && UltiToolsPlugin.class.isAssignableFrom(pluginClass)
                    ? locationFile.getName() : null;
            return readFromJar(location, moduleJar);
        } catch (Exception e) {
            // Best-effort only: never let a bad code source take the caller down.
            LOGGER.log(Level.WARNING, "[UltiTools-API] Failed to read plugin.yml for "
                + pluginClass.getName() + ": " + describe(e));
            return PluginYmlInfo.EMPTY;
        }
    }

    /**
     * Reads {@code plugin.yml} directly from a module's own jar {@code File}, without loading any
     * class from it first.
     * <p>
     * {@link #read(Class)} above needs an already-loaded {@code Class}'s {@code ProtectionDomain}
     * to find the jar -- which is exactly what is not yet available when a module's main class is
     * still being *discovered*. {@code PluginManager}'s main-class discovery used to load every
     * class entry in the jar, in entry order, until one happened to be assignable to
     * {@code UltiToolsPlugin} -- which meant a class that exists only for an optional
     * soft-dependency plugin (e.g. a PlaceholderAPI expansion) was linked, and failed to link, on
     * every server where that optional plugin is absent, well before the real main class was ever
     * reached. Reading the {@code main:} key directly out of {@code plugin.yml} and loading only
     * that one declared class removes the rest of the jar from the discovery path entirely -- the
     * same shape Bukkit/Paper's own {@code PluginDescriptionFile} uses to find a plugin's main
     * class from its {@code main:} key, never by scanning the jar for a matching type.
     *
     * @param jarFile the module's own jar file; may be {@code null} or not a real file
     * @return the module's declared {@code name}, {@code main} and {@code loadAfter}, or
     *         {@link PluginYmlInfo#EMPTY} on any failure path (missing file, no {@code plugin.yml}
     *         entry, unreadable archive, malformed YAML)
     * @since 6.3.0
     */
    public static PluginYmlInfo readFromJarFile(File jarFile) {
        return readFromJarFile(jarFile, (problem, failure) -> logDescriptorWarning(problem, jarFile.getName(), failure));
    }

    @ApiStatus.Internal
    public static PluginYmlInfo readFromStagedJar(File jarFile) {
        return readFromJarFile(jarFile, (problem, failure) -> { });
    }

    /** Reads the JAR of a plugin that is not a module; it needs no {@code main:} here, only its softdepend list. */
    @ApiStatus.Internal
    public static PluginYmlInfo readFromExternalJar(File jarFile, String pluginName) {
        return readFromJarFile(jarFile, (problem, failure) -> LOGGER.log(Level.WARNING, "[UltiTools-API] External plugin '"
                + pluginName + "': " + problem + " in " + jarFile.getName() + ": " + describe(failure)
                + "; UltiTools cannot read its softdepend list"));
    }

    private static PluginYmlInfo readFromJarFile(File jarFile, BiConsumer<String, Exception> report) {
        if (jarFile == null || !jarFile.isFile()) {
            return PluginYmlInfo.EMPTY;
        }
        try (JarFile jar = new JarFile(jarFile)) {
            JarEntry entry = jar.getJarEntry(PLUGIN_YML_ENTRY);
            if (entry == null) {
                // The common case for a jar that is not an UltiTools module jar at all -- inert,
                // not a failure worth a WARNING (the caller decides whether a missing plugin.yml
                // is refusal-worthy for its own purpose).
                return PluginYmlInfo.EMPTY;
            }
            try (InputStream inputStream = jar.getInputStream(entry)) {
                return parse(inputStream);
            }
        } catch (InvalidConfigurationException e) {
            report.accept("Malformed plugin.yml", e);
            return PluginYmlInfo.EMPTY;
        } catch (Exception e) {
            // Codex review, PR #549 round 2 (P2): a SIGNED module jar with a stale or tampered
            // digest for plugin.yml makes JarFile's own verifier throw SecurityException while
            // this entry's InputStream is read -- not an IOException, so a narrower catch here
            // let it escape uncaught into loadPluginMainClass, which calls this method BEFORE its
            // own guarded try, and from there into init()'s per-jar loop, aborting every
            // subsequent jar's load instead of refusing only this one malformed jar. Matches
            // read(Class)'s own catch-all posture above for the identical reason stated in this
            // class's own javadoc: a single bad archive must never take the whole graph down.
            report.accept("Unreadable plugin.yml", e);
            return PluginYmlInfo.EMPTY;
        }
    }

    private static PluginYmlInfo readDirectoryDescriptor(Path descriptor) {
        if (descriptor == null || !Files.isRegularFile(descriptor)) {
            // The common case for test/dev classes directories - silently inert, not a failure.
            return PluginYmlInfo.EMPTY;
        }
        try (InputStream inputStream = Files.newInputStream(descriptor)) {
            return parse(inputStream);
        } catch (IOException | InvalidConfigurationException e) {
            LOGGER.log(Level.WARNING, "[UltiTools-API] Unreadable plugin.yml at "
                + descriptor.toAbsolutePath() + ": " + describe(e));
            return PluginYmlInfo.EMPTY;
        }
    }

    private static PluginYmlInfo readFromJar(URL jarLocation, String moduleJar) {
        try {
            URL fileUrl = CodeSourceLocations.toFile(jarLocation).toURI().toURL();
            URL entryUrl = new URL("jar:" + fileUrl.toExternalForm() + "!/" + PLUGIN_YML_ENTRY);
            JarURLConnection jarConnection = (JarURLConnection) entryUrl.openConnection();
            try (InputStream inputStream = jarConnection.getInputStream()) {
                return parse(inputStream);
            }
        } catch (Exception e) {
            // Missing entry, unreadable archive, or any other JAR-level failure - inert, not
            // fatal. Paper itself treats a module with no plugin.yml the same way here would.
            if (moduleJar != null) {
                logDescriptorWarning("No readable plugin.yml", moduleJar, e);
            } else {
                LOGGER.log(Level.WARNING, "[UltiTools-API] No readable plugin.yml in " + jarLocation + ": " + describe(e));
            }
            return PluginYmlInfo.EMPTY;
        }
    }

    /**
     * Parses a plugin descriptor, whichever plugin it belongs to. Every descriptor the framework reads
     * goes through here: the YAML parser also fails with unchecked exceptions, and a value that contains
     * itself overflows the stack, so one bad file would otherwise stop the caller's work on all the others.
     *
     * @param reader the descriptor text; the caller closes it
     * @return the descriptor, with whole keys: a dot does not separate path segments
     * @throws IOException if the text cannot be read
     * @throws InvalidConfigurationException if the text is not a usable descriptor, for whatever reason
     * @throws SecurityException if the text comes from a signed JAR whose digest does not match
     */
    @ApiStatus.Internal
    public static YamlConfiguration load(Reader reader) throws IOException, InvalidConfigurationException {
        // Permission nodes contain dots, the default separator, and must stay whole keys.
        return load(reader, '\0');
    }

    /** The same reading with another path separator, for the framework's own {@code config.yml}. */
    @ApiStatus.Internal
    public static YamlConfiguration load(Reader reader, char pathSeparator)
            throws IOException, InvalidConfigurationException {
        StringWriter text = new StringWriter();
        reader.transferTo(text);
        YamlConfiguration config = new YamlConfiguration();
        config.options().pathSeparator(pathSeparator);
        try {
            // First, because YamlConfiguration only notices by running out of stack or memory.
            writtenOutSize(compose(text.toString()), new IdentityHashMap<>());
            // Deliberately the instance method, not the static YamlConfiguration.loadConfiguration
            // factory - that swallows IOException/InvalidConfigurationException internally via
            // Bukkit.getLogger(), which requires a live Bukkit server. load(Reader) throws them
            // directly instead, so malformed input is deterministic to detect
            // regardless of whether a Bukkit server happens to be mocked in the calling test.
            config.load(new StringReader(text.toString()));
            return config;
        } catch (YAMLException e) {
            throw new InvalidConfigurationException(e);
        } catch (StackOverflowError e) {
            // The trace is thousands of identical frames; the message says all there is to know.
            throw new InvalidConfigurationException(SELF_REFERENCE + ", or values are nested too deeply");
        } catch (RuntimeException e) {
            throw new InvalidConfigurationException("a key is empty or a value is invalid: " + describe(e), e);
        }
    }

    /** Parses with the limits {@link YamlConfiguration} uses, so that this accepts whatever it accepts. */
    private static @Nullable Node compose(String text) {
        LoaderOptions options = new LoaderOptions();
        options.setMaxAliasesForCollections(Integer.MAX_VALUE);
        options.setCodePointLimit(Integer.MAX_VALUE);
        options.setNestingDepthLimit(100);
        return new Yaml(new SafeConstructor(options)).compose(new StringReader(text));
    }

    /**
     * Measures the descriptor as {@link YamlConfiguration} builds it, which writes every use of an anchor out again:
     * a few hundred bytes of anchors that repeat each other can stand for more values than fit in memory. Refuses one
     * beyond {@link #MAX_VALUES}, and a mapping or list that contains itself, which would overflow the stack.
     *
     * @param sizes the size of every mapping and list seen so far, or {@link #WALKING} while it is being walked
     * @return how many values the node stands for; a long text counts as several, as it can be repeated too
     */
    private static long writtenOutSize(@Nullable Node node, Map<Node, Long> sizes)
            throws InvalidConfigurationException {
        if (!(node instanceof CollectionNode<?> collection)) {
            return node instanceof ScalarNode text ? 1 + text.getValue().length() / TEXT_PER_VALUE : 1;
        }
        Long known = sizes.putIfAbsent(node, WALKING);
        if (known != null) {
            if (known == WALKING) {
                throw new InvalidConfigurationException(SELF_REFERENCE);
            }
            return known;
        }
        long size = 1;
        for (Object child : collection.getValue()) {
            if (child instanceof Node item) {
                size += writtenOutSize(item, sizes);
            } else if (child instanceof NodeTuple entry && Tag.MERGE.equals(entry.getKeyNode().getTag())) {
                Node merged = entry.getValueNode();
                for (Node source : merged instanceof SequenceNode list ? list.getValue() : List.of(merged)) {
                    // A merge key copies entries, so naming its own mapping there is harmless.
                    size += Objects.equals(sizes.get(source), WALKING) ? 0 : writtenOutSize(source, sizes);
                }
            } else if (child instanceof NodeTuple entry) {
                size += writtenOutSize(entry.getKeyNode(), sizes) + writtenOutSize(entry.getValueNode(), sizes);
            }
            if (size > MAX_VALUES) {
                throw new InvalidConfigurationException(TOO_MANY_VALUES);
            }
        }
        sizes.put(node, size);
        return size;
    }

    private static PluginYmlInfo parse(InputStream inputStream) throws IOException, InvalidConfigurationException {
        YamlConfiguration config = load(new InputStreamReader(inputStream, StandardCharsets.UTF_8));
        String name = config.getString("name");
        String main = config.getString("main");
        List<String> loadAfter = config.getStringList("loadAfter");
        // Bukkit's own plugin.yml keys are lowercase, no separator -- "softdepend"/"depend", not
        // "soft-depend"/"soft_depend". getStringList returns an empty list (never null) when the
        // key is absent, matching loadAfter's own established contract.
        List<String> softDepend = config.getStringList("softdepend");
        List<String> depend = config.getStringList("depend");
        // getString renders a non-string scalar with toString(), so "api-version: 620" reads as "620".
        // An unquoted "version: 1.10" is a YAML float and therefore reads as "1.1" -- the same as
        // UltiToolsPlugin's own getString("version"); released modules quote it ('${project.version}').
        String version = config.getString("version");
        String apiVersion = config.getString("api-version");
        return new PluginYmlInfo(name, main, loadAfter, softDepend, depend, version, apiVersion,
                config.getString("bootstrapper"), config);
    }

    /** Copies configuration sections into the plain maps the server's permission parser reads. */
    private static @Nullable Object plainValue(@Nullable Object value) {
        if (!(value instanceof ConfigurationSection section)) {
            return value;
        }
        Map<String, Object> plain = new LinkedHashMap<>();
        section.getValues(false).forEach((key, child) -> plain.put(key, plainValue(child)));
        return Collections.unmodifiableMap(plain);
    }

    private static void logDescriptorWarning(String action, String moduleJar, Exception failure) {
        String details = describe(failure);
        LOGGER.log(Level.WARNING, new Diagnostic(ErrorCode.MODULE_DESCRIPTOR_MAIN_MISSING,
                action + " in module JAR '" + moduleJar + "': " + details).render());
    }

    private static String describe(Throwable failure) {
        return Objects.requireNonNullElse(Diagnostic.descriptionOf(failure), failure.getClass().getName());
    }

    /**
     * The subset of a module's {@code plugin.yml} this framework needs: its declared
     * {@code name:} and {@code main:} (both nullable - absent when the archive has none or
     * reading failed), its {@code loadAfter:} list, and its Bukkit-level {@code softdepend:} /
     * {@code depend:} lists (all three never null; empty when absent or reading failed), and its
     * declared {@code version:} and {@code api-version:} as text (both nullable, like name and
     * main), which the load-failure refusal quotes to identify the module.
     * <p>
     * {@code softDepend} helps classify optional dependencies. A class
     * that fails to load only because it references a type belonging to a plugin the module's own
     * {@code plugin.yml} lists under {@code softdepend:}, and that plugin is not currently
     * installed/enabled, is not a defect in the module -- Bukkit's own {@code softdepend:}
     * contract is precisely "this plugin may be absent; the module must tolerate that". {@code
     * depend} is carried alongside it for the same reason -- a module cannot actually be running
     * at all if a hard {@code depend:} were genuinely missing, but the list is threaded through
     * regardless so a diagnostic message can name it if that ever changes.
     *
     * @since 6.3.0
     */
    public static final class PluginYmlInfo {

        /** The empty result every failure path returns. */
        public static final PluginYmlInfo EMPTY = new PluginYmlInfo(
            null, null, Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), null, null);

        private final String name;
        private final String main;
        private final List<String> loadAfter;
        private final List<String> softDepend;
        private final List<String> depend;
        private final String version;
        private final String apiVersion;
        private final String bootstrapper;
        private final List<String> authors;
        private final String identifyString;
        private final String sourceLanguage;
        private final Object permissions;

        PluginYmlInfo(String name, String main, List<String> loadAfter, List<String> softDepend,
                List<String> depend) {
            this(name, main, loadAfter, softDepend, depend, null, null);
        }

        PluginYmlInfo(String name, String main, List<String> loadAfter, List<String> softDepend,
                List<String> depend, String version, String apiVersion) {
            this(name, main, loadAfter, softDepend, depend, version, apiVersion, null);
        }

        PluginYmlInfo(String name, String main, List<String> loadAfter, List<String> softDepend,
                List<String> depend, String version, String apiVersion, String bootstrapper) {
            this(name, main, loadAfter, softDepend, depend, version, apiVersion, bootstrapper, null);
        }

        private PluginYmlInfo(String name, String main, List<String> loadAfter, List<String> softDepend,
                List<String> depend, String version, String apiVersion, String bootstrapper, YamlConfiguration config) {
            this.authors = config == null ? List.of() : List.copyOf(config.getStringList("authors"));
            this.identifyString = config == null ? null : config.getString("identify-string");
            this.sourceLanguage = config == null ? null : config.getString("source-language");
            this.permissions = config == null ? null : plainValue(config.get("permissions"));
            this.bootstrapper = bootstrapper;
            this.name = name;
            this.main = main;
            this.version = version;
            this.apiVersion = apiVersion;
            this.loadAfter = Collections.unmodifiableList(
                loadAfter == null ? Collections.emptyList() : loadAfter);
            this.softDepend = Collections.unmodifiableList(
                softDepend == null ? Collections.emptyList() : softDepend);
            this.depend = Collections.unmodifiableList(
                depend == null ? Collections.emptyList() : depend);
        }

        /**
         * The module's declared {@code plugin.yml} {@code name:} value.
         *
         * @return the declared name, or {@code null} if absent or unreadable
         * @since 6.3.0
         */
        public String getName() {
            return name;
        }

        /**
         * The module's declared {@code plugin.yml} {@code main:} value.
         *
         * @return the declared main class name, or {@code null} if absent or unreadable
         * @since 6.3.0
         */
        public String getMain() {
            return main;
        }

        /**
         * The module's declared {@code plugin.yml} {@code loadAfter:} list.
         *
         * @return the loadAfter list, never {@code null}; empty if absent or unreadable
         * @since 6.3.0
         */
        public List<String> getLoadAfter() {
            return loadAfter;
        }

        /**
         * The module's declared {@code plugin.yml} {@code softdepend:} list -- plugin names this
         * module integrates with optionally.
         *
         * @return the softdepend list, never {@code null}; empty if absent or unreadable
         * @since 6.3.0
         */
        public List<String> getSoftDepend() {
            return softDepend;
        }

        /**
         * The module's declared {@code plugin.yml} {@code depend:} list -- plugin names this
         * module requires to be present.
         *
         * @return the depend list, never {@code null}; empty if absent or unreadable
         * @since 6.3.0
         */
        public List<String> getDepend() {
            return depend;
        }

        /**
         * The module's declared {@code plugin.yml} {@code version:} value, as text.
         *
         * @return the declared version, or {@code null} if absent or unreadable
         * @since 6.3.0
         */
        public String getVersion() {
            return version;
        }

        /**
         * The module's declared {@code plugin.yml} {@code api-version:} value -- the UltiTools API
         * level the module was written for -- as text.
         *
         * @return the declared api-version, or {@code null} if absent or unreadable
         * @since 6.3.0
         */
        public String getApiVersion() {
            return apiVersion;
        }

        /**
         * The declared {@code identify-string:} as written.
         *
         * @return the declared value, or {@code null} if absent or unreadable
         * @since 7.19.0
         */
        @ApiStatus.Internal
        public @Nullable String getIdentifyString() {
            return identifyString;
        }

        /**
         * The optional early-start entry point, read without loading a module class.
         *
         * @return the declared bootstrapper class name, or {@code null} when absent
         * @since 7.0.0
         */
        public String getBootstrapper() {
            return bootstrapper;
        }

        /**
         * The declared {@code permissions:} value as written: a map from node name to definition when
         * well formed.
         *
         * @return the declared value, or {@code null} when absent
         * @since 7.10.0
         */
        @ApiStatus.Internal
        public @Nullable Object getPermissions() {
            return permissions;
        }
    }
}
