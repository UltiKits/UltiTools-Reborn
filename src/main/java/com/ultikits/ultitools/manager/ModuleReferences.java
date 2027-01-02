package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.compat.ClassBytes;
import com.ultikits.ultitools.compat.ClassBytes.Member;
import com.ultikits.ultitools.compat.ClassBytes.Shape;
import com.ultikits.ultitools.compat.ClassBytes.Use;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.Nullable;

/**
 * Finds what the classes of a module use and this server or UltiTools does not have. It only reads class files: no class
 * is loaded for it.
 * <p>
 * It does not see names used through reflection, annotations, a member that is no longer accessible or became static, and
 * a class that became an interface. It says nothing about a member of a class whose parents it cannot all find, because
 * one of them can come from another plugin or module, and nothing about a class that a plugin the module can use has. A
 * class that catches the error for a missing class, field or method is ready to miss one, so those are not named;
 * compilers write such a class for each {@code switch} over an enum.
 */
final class ModuleReferences {
    private static final String ULTITOOLS = "com/ultikits/ultitools/";
    private static final List<String> SERVER = List.of("org/bukkit/", "io/papermc/", "com/destroystokyo/", "org/spigotmc/",
            "co/aikar/timings/", "net/minecraft/", "com/mojang/", "net/kyori/", "net/md_5/bungee/api/chat/",
            "net/md_5/bungee/api/Chat", "net/md_5/bungee/chat/");
    private static final String NO_CLASS = "java/lang/NoClassDefFoundError";
    private static final String NO_METHOD = "java/lang/NoSuchMethodError";
    private static final String NO_FIELD = "java/lang/NoSuchFieldError";
    private static final String LINKAGE = "java/lang/LinkageError";
    private static final String INCOMPATIBLE = "java/lang/IncompatibleClassChangeError";
    private static final Set<String> ERRORS = Set.of(NO_CLASS, NO_METHOD, NO_FIELD, LINKAGE, INCOMPATIBLE);
    /** Where authors put the libraries they pack into their own package. */
    private static final Pattern LIBRARIES = Pattern.compile("/(libs?|shaded?|relocated)/");
    private static final Pattern TYPE = Pattern.compile("L([^;]+);");
    private static final Pattern PAPER_API = Pattern.compile(
            "<artifactId>\\s*paper-api\\s*</artifactId>\\s*<version>\\s*([^<\\s]+)\\s*</version>");
    private static final Pattern GAME_VERSION = Pattern.compile("(\\d+(?:\\.\\d+)+)(?:-.*|\\.build\\..*)?");
    private static final int OWN_PACKAGE_PARTS = 3;

    /**
     * @param names     what is missing, as shown to a server owner, in alphabetical order
     * @param server    whether something of the server is missing, and not only of UltiTools
     * @param builtWith the Minecraft version of the Paper API the module was compiled with, if its JAR tells
     */
    record Missing(List<String> names, boolean server, @Nullable String builtWith) { }

    private final List<ClassLoader> loaders;
    /** Of other plugins whose classes the modules can use. */
    private final List<ClassLoader> plugins;
    private final Map<String, Optional<Shape>> shared = new HashMap<>();

    ModuleReferences(List<ClassLoader> plugins) {
        // The order in which a module gets its classes. Not through its own loader: that of a Paper plugin gives its
        // classes access to the server, but finds only the files of its own JAR.
        loaders = List.of(Bukkit.class.getClassLoader(), UltiTools.class.getClassLoader());
        this.plugins = plugins;
    }

    /**
     * @param main   the name of the module's main class
     * @param loader its class loader, which can also find libraries that are neither in its JAR nor in the server
     * @return {@code null} if nothing is missing
     */
    @Nullable Missing missing(File file, String main, ClassLoader loader) throws IOException {
        if (find("org/bukkit/Bukkit") == null || find(ULTITOOLS + "UltiTools") == null) {
            return null; // Then not finding something else would say nothing either.
        }
        try (JarFile jar = new JarFile(file)) {
            var reader = new Reader(jar, loader);
            String own = ownPackage(main);
            Set<Use> missing = new TreeSet<>(ModuleReferences::compare);
            for (String name : reader.files.keySet()) {
                if (name.startsWith(own) && name.endsWith(".class") && !name.startsWith("META-INF/")
                        && !LIBRARIES.matcher(name.substring(Math.max(0, own.length() - 1))).find()) {
                    missing.addAll(reader.absent(reader.read(name)));
                }
            }
            return missing.isEmpty() ? null : new Missing(missing.stream().map(ModuleReferences::shown).toList(),
                    missing.stream().anyMatch(use -> !use.owner().startsWith(ULTITOOLS)), reader.builtWith());
        }
    }

    /** The package of the main class, without the parts below {@code org.example.shop}. */
    private static String ownPackage(String main) {
        String[] parts = main.split("\\.");
        int length = Math.min(OWN_PACKAGE_PARTS, parts.length - 1);
        return length == 0 ? "" : String.join("/", List.of(parts).subList(0, length)) + "/";
    }

    private static int compare(Use one, Use other) {
        int shown = shown(one).compareTo(shown(other));
        return shown == 0 ? one.toString().compareTo(other.toString()) : shown;
    }

    private static String shown(Use use) {
        String owner = use.owner().replace('/', '.').replace('$', '.');
        if (use.member() == null) {
            return owner;
        }
        String type = use.owner().substring(use.owner().lastIndexOf('/') + 1).replace('$', '.');
        return use.isConstructor() ? "new " + type : type + "." + use.member();
    }

    /** Whether a class with this name, with dots or slashes, belongs to the server. */
    static boolean isOfServer(String type) {
        return SERVER.stream().anyMatch(type.replace('.', '/')::startsWith);
    }

    /** Whether everything with this name comes from the server or UltiTools. */
    private static boolean isProvided(String type) {
        return type.startsWith(ULTITOOLS) || isOfServer(type);
    }

    /** Looks in the server and in UltiTools. */
    private @Nullable Shape find(String type) {
        return shared.computeIfAbsent(type, name -> loaders.stream().map(loader -> shape(loader, name))
                .filter(Objects::nonNull).findFirst()).orElse(null);
    }

    private static @Nullable Shape shape(ClassLoader loader, String type) {
        try (InputStream in = loader.getResourceAsStream(type + ".class")) {
            return in == null ? null : ClassBytes.shape(in.readAllBytes());
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }

    /** One module. */
    private final class Reader {
        private final JarFile jar;
        private final ClassLoader loader;
        private final Map<String, JarEntry> files = new LinkedHashMap<>();
        /** What only this module has. */
        private final Map<String, Optional<Shape>> own = new HashMap<>();
        /** What another class of the module uses too. */
        private final Set<Use> present = new HashSet<>();

        Reader(JarFile jar, ClassLoader loader) {
            this.jar = jar;
            this.loader = loader;
            jar.stream().forEach(entry -> files.put(entry.getName(), entry));
        }

        byte[] read(String file) throws IOException {
            try (InputStream in = jar.getInputStream(files.get(file))) {
                return in.readAllBytes();
            }
        }

        /** What this class uses and its module cannot get. */
        Set<Use> absent(byte[] code) {
            Set<Use> absent = new TreeSet<>(ModuleReferences::compare);
            Set<String> caught = new HashSet<>();
            for (Use use : ClassBytes.uses(code,
                    type -> isProvided(type) || ERRORS.contains(type) || files.containsKey(type + ".class"))) {
                if (ERRORS.contains(use.owner())) {
                    caught.add(use.owner());
                }
                if (present.contains(use)) {
                    continue;
                }
                if (use.member() == null) {
                    addIfAbsent(use.owner(), absent);
                } else if (!lacks(use.owner(), use)) {
                    present.add(use);
                } else {
                    String provided = firstProvided(use.owner());
                    if (provided != null) {
                        absent.add(new Use(provided, use.member(), use.descriptor()));
                    }
                }
            }
            // Types that only appear in a declaration, such as the event of a listener that ignores it.
            for (Member declared : ClassBytes.shape(code).members()) {
                Matcher type = TYPE.matcher(declared.descriptor());
                while (type.find()) {
                    addIfAbsent(type.group(1), absent);
                }
            }
            absent.removeIf(use -> errorsFor(use).stream().anyMatch(caught::contains));
            return absent;
        }

        /** What the server throws when a class gets to this use, and its superclasses that only such errors have. */
        private static List<String> errorsFor(Use use) {
            return use.descriptor() == null ? List.of(NO_CLASS, LINKAGE)
                    : List.of(use.descriptor().charAt(0) == '(' ? NO_METHOD : NO_FIELD, INCOMPATIBLE, LINKAGE);
        }

        private void addIfAbsent(String type, Set<Use> absent) {
            if (isProvided(type) && isAbsent(type)) {
                // A class without its surrounding one would only be named twice.
                int nested = type.lastIndexOf('$');
                if (nested > 0 && isAbsent(type.substring(0, nested))) {
                    addIfAbsent(type.substring(0, nested), absent);
                } else {
                    absent.add(new Use(type, null, null));
                }
            }
        }

        private boolean isAbsent(String type) {
            return resolve(type) == null && plugins.stream().allMatch(plugin -> plugin.getResource(type + ".class") == null);
        }

        /** As the loaders do, the server comes before the JAR. */
        private @Nullable Shape resolve(String type) {
            String file = type + ".class";
            Shape found = files.containsKey(file) && !isProvided(type) ? null : find(type);
            return found != null ? found : own.computeIfAbsent(type, name -> {
                try {
                    return Optional.ofNullable(files.containsKey(file) ? ClassBytes.shape(read(file)) : shape(loader, name));
                } catch (IOException unreadable) {
                    throw new UncheckedIOException(unreadable);
                }
            }).orElse(null);
        }

        /** Whether the class and all its parents are known and none of them declares the member. */
        private boolean lacks(String type, Use use) {
            Shape shape = resolve(type);
            return shape != null && !shape.members().contains(new Member(use.member(), use.descriptor()))
                    && (use.isConstructor() || shape.parents().stream().allMatch(parent -> lacks(parent, use)));
        }

        /** The class itself or the first one it inherits from that the server or UltiTools provides. */
        private @Nullable String firstProvided(String type) {
            if (isProvided(type)) {
                return type;
            }
            Shape shape = resolve(type);
            return shape == null ? null : shape.parents().stream().map(this::firstProvided)
                    .filter(Objects::nonNull).findFirst().orElse(null);
        }

        /** Maven packs the pom.xml of the module and of each library; a version they disagree on tells nothing. */
        private @Nullable String builtWith() throws IOException {
            Set<String> versions = new TreeSet<>();
            for (String file : files.keySet()) {
                if (!file.startsWith("META-INF/maven/") || !file.endsWith("/pom.xml")) {
                    continue;
                }
                String pom = new String(read(file), StandardCharsets.UTF_8);
                Matcher api = PAPER_API.matcher(pom);
                while (api.find()) {
                    Matcher game = GAME_VERSION.matcher(property(pom, api.group(1)));
                    if (game.matches()) {
                        versions.add(game.group(1));
                    }
                }
            }
            return versions.size() == 1 ? versions.iterator().next() : null;
        }

        private static String property(String pom, String value) {
            if (!value.startsWith("${")) {
                return value;
            }
            String name = Pattern.quote(value.substring(2, value.length() - 1));
            Matcher property = Pattern.compile("<" + name + ">\\s*([^<\\s]+)\\s*</" + name + ">").matcher(pom);
            return property.find() ? property.group(1) : "";
        }
    }
}
