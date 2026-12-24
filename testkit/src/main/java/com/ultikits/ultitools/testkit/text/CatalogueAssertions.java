package com.ultikits.ultitools.testkit.text;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.ChoiceFormat;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.LocaleResolver;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.Catalogue;
import com.ultikits.ultitools.text.internal.CatalogueLoader;
import com.ultikits.ultitools.text.internal.LocaleNames;
import com.ultikits.ultitools.text.internal.MessageRenderer;
import com.ultikits.ultitools.utils.CodeSourceLocations;
import com.ultikits.ultitools.utils.DirectoryModuleDescriptor;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ComponentIteratorFlag;
import net.kyori.adventure.text.ComponentIteratorType;
import net.kyori.adventure.text.KeybindComponent;
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.ParsingException;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;

/**
 * Experimental checks that the bundled {@code messages/<locale>.yml} files of one module or external
 * plugin agree with each other. No server is started and no source code is read: a key that the code
 * uses but no file defines is not reported.
 *
 * <pre>{@code
 * CatalogueAssertions.of(MyModule.class).requireLocales("en", "zh")
 *         .sameKeysInEveryLocale().sameArgumentsInEveryLocale().everyValueParses();
 * }</pre>
 *
 * Each check lists everything it found in one {@link AssertionError}. The comparisons cover the files
 * that exist, so call {@link #requireLocales} as well: a single file always agrees with itself.
 *
 * @since 7.10.0
 */
@ApiStatus.Experimental
public final class CatalogueAssertions {
    private static final TagResolver STANDARD_TAGS = TagResolver.standard();
    private static final Pattern ARGUMENT_NAME = Pattern.compile("[a-z0-9_-]+");

    private final String project;
    private final Catalogue catalogue;
    private final SortedMap<Locale, SortedMap<String, String>> files = new TreeMap<>(Comparator.comparing(Locale::toString));

    private CatalogueAssertions(String project, Catalogue catalogue) {
        this.project = project;
        this.catalogue = catalogue;
        catalogue.entries().forEach((locale, values) -> files.put(locale, new TreeMap<>(values)));
    }

    /**
     * Reads the message files packaged with a main class, from its JAR or class directory, by the
     * framework's own loading rules. If a class directory has no {@code messages} folder, the folder beside
     * the separate {@code plugin.yml} that names this main class is read instead; for an external plugin
     * that can also be a {@code paper-plugin.yml}.
     *
     * @param mainClass the module's {@link UltiToolsPlugin} class, or the {@link JavaPlugin} class of a
     *         plugin that connects through {@code UltiToolsAPI.connect(this)}
     * @return the checks for that project's files
     * @throws AssertionError if there are no messages, or the framework would log a warning for one of
     *         the files (for example malformed YAML, or a regional file without its base language)
     * @throws IllegalArgumentException if the class is neither kind of main class
     */
    public static CatalogueAssertions of(Class<?> mainClass) {
        boolean external = JavaPlugin.class.isAssignableFrom(mainClass);
        if (!external && !UltiToolsPlugin.class.isAssignableFrom(mainClass)) {
            throw new IllegalArgumentException(mainClass.getName() + " extends neither UltiToolsPlugin nor JavaPlugin.");
        }
        String project = mainClass.getSimpleName();
        URL root = resourceRoot(mainClass);
        var loaded = new CatalogueLoader().load(MessageKey.namespaceFor(project), Locale.ENGLISH, root, external);
        failIfAny(project + ": UltiTools would log a warning for these message files", loaded.diagnostics());
        if (loaded.catalogue().entries().values().stream().allMatch(Map::isEmpty)) {
            throw new AssertionError("No messages for " + project + ": expected messages/<locale>.yml in " + root);
        }
        return new CatalogueAssertions(project, loaded.catalogue());
    }

    private static URL resourceRoot(Class<?> mainClass) {
        Class<?> located = CodeSourceLocations.findLocatedClass(mainClass);
        if (located == null) {
            throw new IllegalArgumentException(mainClass.getName() + " has no code location to read messages from.");
        }
        try {
            Path classes = CodeSourceLocations.directoryOf(located);
            if (classes != null && !Files.isDirectory(classes.resolve("messages"))) {
                Path descriptor = JavaPlugin.class.isAssignableFrom(mainClass)
                        ? DirectoryModuleDescriptor.find(located, classes, "paper-plugin.yml") : null;
                if (descriptor == null) {
                    descriptor = DirectoryModuleDescriptor.find(located, classes);
                }
                if (descriptor != null) {
                    return descriptor.getParent().toUri().toURL();
                }
            }
            return located.getProtectionDomain().getCodeSource().getLocation();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /**
     * Requires a file for each of these locales. Others may exist.
     *
     * @param locales file names without {@code .yml}, such as {@code "en"} or {@code "zh_TW"}
     * @return this object
     * @throws IllegalArgumentException if no locale is given or one is not a language or language-region code
     */
    public CatalogueAssertions requireLocales(String... locales) {
        if (locales.length == 0) {
            throw new IllegalArgumentException("Name at least one locale.");
        }
        var missing = new ArrayList<String>();
        for (String name : locales) {
            Locale locale = LocaleNames.parse(name)
                    .orElseThrow(() -> new IllegalArgumentException("Invalid message locale: " + name));
            if (!files.containsKey(locale)) {
                missing.add(name);
            }
        }
        if (!missing.isEmpty()) {
            throw new AssertionError(project + ": Missing " + String.join(", ", missing) + " in messages/; found "
                    + files.keySet().stream().map(Locale::toString).collect(Collectors.joining(", ")));
        }
        return this;
    }

    /**
     * Requires every locale to define every key. A regional file such as {@code zh_TW.yml} may omit a
     * key that its base language defines, because the framework takes it from there.
     *
     * @return this object
     */
    public CatalogueAssertions sameKeysInEveryLocale() {
        var all = files.values().stream().flatMap(values -> values.keySet().stream())
                .collect(Collectors.toCollection(TreeSet::new));
        var problems = new ArrayList<String>();
        for (Locale locale : files.keySet()) {
            var missing = all.stream().filter(path -> !catalogue.isDefined(path, locale)).toList();
            if (!missing.isEmpty()) {
                problems.add(locale + " lacks " + String.join(", ", missing));
            }
        }
        failIfAny(project + ": Message files define different keys", problems);
        return this;
    }

    /**
     * Requires each key to use the same argument names in every file that defines it, including names
     * inside hover text and the branches of a {@code choice} format. Formats may differ.
     *
     * <p>Where the framework replaces arguments, a tag that MiniMessage does not know counts as one; escape
     * literal text there as {@code \<name>}. The framework does not replace arguments in the command, text or
     * URL inside a {@code click} or {@code insert} tag, so {@code <name>} there is not compared. Do not escape
     * it: players would see the backslash. An argument named after a built-in tag that works on its own, such as
     * {@code <gold>} or {@code <newline>}, cannot be told from that tag and is not compared.
     *
     * @return this object
     */
    public CatalogueAssertions sameArgumentsInEveryLocale() {
        var used = new TreeMap<String, Map<String, SortedSet<String>>>();
        var problems = new ArrayList<String>();
        files.forEach((locale, values) -> values.forEach((path, template) -> {
            try {
                used.computeIfAbsent(path, ignored -> new LinkedHashMap<>())
                        .put(locale.toString(), ArgumentCollector.collect(template).names);
            } catch (ParsingException malformed) {
                problems.add(locale + " " + path + ": " + malformed.getMessage());
            }
        }));
        used.forEach((path, byLocale) -> {
            if (byLocale.values().stream().distinct().count() > 1) {
                problems.add(path + ": " + byLocale.entrySet().stream()
                        .map(entry -> entry.getKey() + " uses " + (entry.getValue().isEmpty() ? "no arguments"
                                : entry.getValue().stream().map(name -> "<" + name + ">").collect(Collectors.joining(", "))))
                        .collect(Collectors.joining("; ")));
            }
        });
        failIfAny(project + ": Translations use different arguments", problems);
        return this;
    }

    /**
     * Requires the framework to render every value without a format warning: no legacy section-sign codes, no
     * built-in tag with a value it does not accept, such as {@code <color:nope>}, and every argument format is
     * valid for a number or for a date and time. The renderer is lenient, so an
     * unclosed tag is not an error; an unknown tag counts as an argument, see {@link #sameArgumentsInEveryLocale}.
     *
     * @return this object
     */
    public CatalogueAssertions everyValueParses() {
        var problems = new ArrayList<String>();
        files.forEach((locale, values) -> values.forEach((path, template) -> {
            try {
                var arguments = ArgumentCollector.collect(template);
                formatProblems(locale, path, arguments).forEach((name, problem) -> {
                    String rejected = arguments.rejectedBuiltIns.get(name);
                    problems.add(locale + " " + path + (rejected == null
                            ? ": Invalid format for <" + name + ">: " + problem
                            : ": Invalid tag <" + name + ">: " + rejected));
                });
            } catch (ParsingException malformed) {
                problems.add(locale + " " + path + ": " + malformed.getMessage());
            }
        }));
        failIfAny(project + ": Message values do not parse", problems);
        return this;
    }

    /** The files do not say whether an argument is a number or a time, so a format must fail as both. */
    private SortedMap<String, String> formatProblems(Locale locale, String path, ArgumentCollector arguments) {
        var problems = new TreeMap<String, String>();
        if (arguments.names.isEmpty()) {
            return problems;
        }
        var asNumber = new TreeMap<String, String>();
        // Each limit selects one branch of a choice format.
        for (double value : arguments.choiceLimits) {
            asNumber.putAll(renderProblems(locale, path, arguments.names, name -> Arg.number(name, value)));
        }
        var asTime = renderProblems(locale, path, arguments.names, name -> Arg.time(name, Instant.EPOCH));
        asNumber.forEach((name, problem) -> {
            if (asTime.containsKey(name)) {
                problems.put(name, "as a number: " + problem + "; as a time: " + asTime.get(name));
            }
        });
        return problems;
    }

    /** Renders with the framework's renderer and returns the problem it logs for each argument. */
    private Map<String, String> renderProblems(Locale locale, String path, SortedSet<String> names, Function<String, Arg> value) {
        var problems = new TreeMap<String, String>();
        var logger = Logger.getAnonymousLogger();
        logger.setLevel(Level.ALL);
        logger.setFilter(record -> {
            problems.put(String.valueOf(record.getParameters()[2]), String.valueOf(record.getThrown().getMessage()));
            return false;
        });
        var key = MessageKey.of(catalogue.namespace(), path);
        new MessageRenderer(namespace -> catalogue, new OneLocale(locale), logger)
                .render(Text.of(key, names.stream().map(value).toArray(Arg[]::new)), locale);
        return problems;
    }

    private static void failIfAny(String summary, List<String> problems) {
        if (!problems.isEmpty()) {
            throw new AssertionError(summary + ":\n  " + String.join("\n  ", problems));
        }
    }

    private record OneLocale(Locale fallback) implements LocaleResolver {
        @Override
        public Locale resolve(Audience audience) {
            return fallback;
        }

        @Override
        public Optional<Locale> forced() {
            return Optional.of(fallback);
        }
    }

    /**
     * Parses like the framework's renderer, with a marker for each tag that only an argument could resolve.
     * MiniMessage also asks a resolver about tags in quoted text that it then keeps as text, for example a
     * click command, so only the markers in the result count.
     */
    private static final class ArgumentCollector implements TagResolver {
        private static final String MARKER = "ultitools.testkit.argument:";

        private final SortedSet<String> names = new TreeSet<>();
        private final Set<String> appliedBuiltIns = new HashSet<>();
        private final Map<String, String> rejectedBuiltIns = new HashMap<>();
        private final SortedSet<Double> choiceLimits = new TreeSet<>(List.of(1.0));

        static ArgumentCollector collect(String template) {
            var collector = new ArgumentCollector();
            Component parsed = MiniMessage.builder().tags(collector).build().deserialize(template);
            for (Component part : parsed.iterable(ComponentIteratorType.DEPTH_FIRST,
                    EnumSet.allOf(ComponentIteratorFlag.class))) {
                if (part instanceof KeybindComponent marker && marker.keybind().startsWith(MARKER)) {
                    collector.names.add(marker.keybind().substring(MARKER.length()));
                }
            }
            return collector;
        }

        @Override
        public boolean has(String name) {
            return STANDARD_TAGS.has(name) || ARGUMENT_NAME.matcher(name).matches();
        }

        @Override
        public Tag resolve(String name, ArgumentQueue arguments, Context context) {
            if (STANDARD_TAGS.has(name)) {
                try {
                    Tag builtIn = STANDARD_TAGS.resolve(name, arguments, context);
                    appliedBuiltIns.add(name);
                    return builtIn;
                } catch (ParsingException incomplete) {
                    // MiniMessage also asks about closing tags: </click> arrives as a click tag without an action.
                    if (appliedBuiltIns.contains(name)) {
                        throw incomplete;
                    }
                    // Otherwise it can only be an argument, for example <score> without a scoreboard member.
                    rejectedBuiltIns.putIfAbsent(name, incomplete.detailMessage());
                    arguments.reset();
                }
            }
            if (!ARGUMENT_NAME.matcher(name).matches()) {
                return null;
            }
            List<Component> branches = List.of();
            if (arguments.hasNext() && "choice".equals(arguments.pop().value()) && arguments.hasNext()) {
                branches = parseBranches(arguments.pop().value(), context);
            }
            return Tag.selfClosingInserting(Component.keybind(MARKER + name).children(branches));
        }

        private List<Component> parseBranches(String pattern, Context context) {
            ChoiceFormat choice;
            try {
                choice = new ChoiceFormat(pattern);
            } catch (IllegalArgumentException malformed) {
                return List.of(); // everyValueParses reports it with the renderer's own message.
            }
            for (double limit : choice.getLimits()) {
                choiceLimits.add(limit);
            }
            var branches = new ArrayList<Component>();
            for (Object branch : choice.getFormats()) {
                branches.add(context.deserialize((String) branch));
            }
            return branches;
        }
    }
}
