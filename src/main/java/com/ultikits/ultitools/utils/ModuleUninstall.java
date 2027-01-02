package com.ultikits.ultitools.utils;

import static com.ultikits.ultitools.text.Arg.string;
import static com.ultikits.ultitools.utils.ModuleFileTransactions.text;
import static com.ultikits.ultitools.utils.PluginInstallUtils.normalizeIdentifyString;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;

import org.bukkit.command.CommandSender;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.manager.ModuleJarIndex;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.utils.PluginInstallUtils.PendingResult;
import com.ultikits.ultitools.utils.PluginInstallUtils.UninstallRefusedException;

final class ModuleUninstall {
    private final Logger logger;
    private final Supplier<UltiTools> framework;
    private final Function<UltiTools, ModuleFileTransactions> journals;
    private final Supplier<String> frameworkNotRunning;

    ModuleUninstall(Logger logger, Supplier<UltiTools> framework, Function<UltiTools, ModuleFileTransactions> journals,
                    Supplier<String> frameworkNotRunning) {
        this.logger = logger;
        this.framework = framework;
        this.journals = journals;
        this.frameworkNotRunning = frameworkNotRunning;
    }

    /**
     * What a filesystem probe answered, keeping "unknown" out of "no".
     *
     * <p>{@code File}'s predicates return {@code false} both when the answer is no and when the
     * answer could not be obtained -- an ancestor that cannot be searched, a policy that refuses.
     * Every yes/no question this uninstall asks the filesystem goes through {@link #probe(File)}
     * so the two cannot be confused; the sweep table in the pull request lists them.
     */
    private enum Presence {
        /** It is there, and it is a regular file. */
        REGULAR_FILE,
        /** It is there, and it is a directory. */
        DIRECTORY,
        /** It is there and is neither -- a link to nowhere, a device, a socket. */
        OTHER,
        /** It is definitively not there. */
        ABSENT,
        /** The question could not be answered. */
        UNKNOWN
    }

    /**
     * What is at {@code file}, without following links, distinguishing "not there" from "could not
     * be determined".
     *
     * @param file the path to probe
     * @return what is there
     */
    private Presence probe(File file) {
        return probe(file, java.nio.file.LinkOption.NOFOLLOW_LINKS);
    }

    /**
     * What is at {@code file} with links followed: the question "is this one of the files the
     * module loader would open?", which is a different question from "is anything at this path?".
     *
     * <p>{@code PluginManager#init} opens each entry through {@code new JarFile(file)}, which
     * follows links, so a link to a real JAR is a file it loads from. The access question keeps
     * {@code NOFOLLOW_LINKS}, because that is what separates absence from a denial; this one must
     * match the loader.
     *
     * @param file the path to probe
     * @return what is at the end of it
     */
    private Presence probeFollowingLinks(File file) {
        return probe(file, new java.nio.file.LinkOption[0]);
    }

    /**
     * {@link #probe(File)} with the link options to use.
     *
     * @param file    the path to probe
     * @param options how to treat a symbolic link
     * @return what is there
     */
    private Presence probe(File file, java.nio.file.LinkOption... options) {
        try {
            java.nio.file.attribute.BasicFileAttributes attributes = Files.readAttributes(
                    file.toPath(), java.nio.file.attribute.BasicFileAttributes.class, options);
            if (attributes.isDirectory()) {
                return Presence.DIRECTORY;
            }
            return attributes.isRegularFile() ? Presence.REGULAR_FILE : Presence.OTHER;
        } catch (java.nio.file.NoSuchFileException absent) {
            return Presence.ABSENT;
        } catch (IOException | SecurityException | java.nio.file.InvalidPathException e) {
            logger.log(Level.FINE, "Could not determine what is at " + file, e);
            return Presence.UNKNOWN;
        }
    }

    /**
     * The JAR a module class was loaded from, or {@code null} when it was not loaded from one.
     *
     * <p>The loaded instance is the authority on which file it came from, whatever that file's
     * {@code plugin.yml} says now: the file may have been replaced or edited since the start, and a
     * module registered from code has no {@code plugin.yml} entry the loader read at all. So the
     * framework asks the instance, exactly as {@code UltiToolsPlugin} itself does when it reads its
     * own embedded resources.
     *
     * <p>A code source that is a directory is a development checkout rather than an installed JAR
     * and answers nothing about which file to delete. One that cannot be probed is still named:
     * the module was loaded from it, and a probe that cannot answer is not an answer of "no".
     *
     * @param moduleClass the loaded module's class
     * @return the JAR, or {@code null} when there is none to name
     */
    File codeSourceJarOf(Class<?> moduleClass) {
        try {
            java.security.CodeSource source = moduleClass.getProtectionDomain().getCodeSource();
            if (source == null || source.getLocation() == null) {
                return null;
            }
            File location = resolveCodeSourceFile(source.getLocation());
            return probeFollowingLinks(location) == Presence.DIRECTORY ? null : location;
        } catch (SecurityException | IllegalArgumentException e) {
            logger.log(Level.FINE, "Could not read the code source of " + moduleClass, e);
            return null;
        }
    }

    /**
     * Whether which JAR a module was loaded from could be determined at all.
     *
     * <p>Three answers through one value, because the difference matters: a file is the JAR the
     * module came from; a directory is an exploded development checkout, which is no JAR at all and
     * says so; and {@code null} is "could not be determined" -- a code source a policy refuses to
     * reveal, or a class that has none. Unknown is not "none": while it holds, any entry matched
     * only by a name might be that running module's own JAR.
     *
     * @param moduleClass the loaded module's class
     * @return the code source's location, or {@code null} when it could not be determined
     */
    File codeSourceLocationOf(Class<?> moduleClass) {
        try {
            java.security.CodeSource source = moduleClass.getProtectionDomain().getCodeSource();
            if (source == null || source.getLocation() == null) {
                return null;
            }
            return resolveCodeSourceFile(source.getLocation());
        } catch (SecurityException | IllegalArgumentException e) {
            logger.log(Level.FINE, "Could not read the code source of " + moduleClass, e);
            return null;
        }
    }

    /** A code source URL as a file, whatever escaping it carries. */
    private static File resolveCodeSourceFile(URL location) {
        try {
            return new File(location.toURI());
        } catch (java.net.URISyntaxException e) {
            String rawPath = location.getPath();
            return new File(rawPath.startsWith("/") ? rawPath : rawPath.substring(1));
        }
    }

    /**
     * What one archive says about which module it holds -- the single reader both identity
     * resolution and entry classification use, so the two cannot drift apart.
     */
    private record ArchiveIdentity(EntryState state, String declaredName, String declaredMain, String identifier) {
        /**
         * @param declaredMain the {@code main:} its {@code plugin.yml} declares: the one entry the module loader reads (#516)
         * @param identifier   the normalised {@code identify-string:} it declares, or {@code null}
         */
        private ArchiveIdentity {
        }

        private ArchiveIdentity(EntryState state, String declaredName) {
            this(state, declaredName, null, null);
        }

        /** Whether the archive was read and declares a module name. */
        private boolean declaresAName() {
            return declaredName != null;
        }

        /** Whether the argument is the name or the identifier this archive declares. */
        private boolean answersTo(String requested) {
            return declaresAName() && (requested.equals(declaredName)
                    || identifier != null && identifier.equals(normalizeIdentifyString(requested)));
        }
    }

    /**
     * Reads what an archive declares about itself.
     *
     * <p>The one place a {@code plugin.yml} is opened. Four outcomes, each a positive answer:
     * it declares a name; it opened and declares none (no {@code plugin.yml}, or one without a
     * {@code name:} key -- which say the same thing, since a module needs no metadata at all);
     * it could not be opened or parsed; or the entry is one the module loader itself would never
     * load.
     *
     * @param file the entry
     * @return what it says about itself
     */
    private ArchiveIdentity readArchive(File file) {
        // The same `.jar` test the start-up scan applies to this folder (ModuleFileTransactions#moduleJars):
        // an entry it would never load can hold no module, whatever it contains. This is the one
        // decision taken from the file's own name, and it is taken to stay in step with the loader
        // rather than to identify anything -- if that filter ever changes, this must change with it.
        if (!file.getName().endsWith(".jar")) {
            return new ArchiveIdentity(EntryState.NOT_THIS_MODULES, null);
        }
        // Links followed: this asks what the loader would open, and `new JarFile(file)` follows
        // them. A link to a real JAR is a file the module loads from, so calling it unidentifiable
        // would leave a JAR that loads the module again; only a link that resolves to nothing, or
        // that cannot be resolved at all, identifies nothing.
        Presence presence = probeFollowingLinks(file);
        if (presence == Presence.DIRECTORY) {
            return new ArchiveIdentity(EntryState.NOT_THIS_MODULES, null);
        }
        if (presence != Presence.REGULAR_FILE) {
            return new ArchiveIdentity(EntryState.UNDETERMINED, null);
        }
        try (java.util.jar.JarFile jarFile = new java.util.jar.JarFile(file)) {
            java.util.jar.JarEntry entry = jarFile.getJarEntry("plugin.yml");
            if (entry == null) {
                // Reported as undetermined rather than passed over. This dates from before #548,
                // when a module needed no plugin.yml at all; since #548 the start-up scan refuses a
                // JAR whose plugin.yml has no main:, so such a JAR cannot load a module by itself.
                // It is still named, without being called a copy, which is the conservative side:
                // whether to stop naming it changes what the operator is told, never what is
                // deleted, and deciding it from the archive's classes is the approach this work
                // removed. (#516 identifies a copy by its plugin.yml main:, which this lacks.)
                return new ArchiveIdentity(EntryState.UNDETERMINED, null);
            }
            return readDeclaredName(jarFile, entry, file);
        } catch (IOException | SecurityException e) {
            logger.log(Level.FINE, "Could not read " + file, e);
            return new ArchiveIdentity(EntryState.UNDETERMINED, null);
        }
    }

    /**
     * The {@code name} a {@code plugin.yml} declares, if it declares one.
     *
     * @param jarFile the archive
     * @param entry   its {@code plugin.yml}
     * @param file    the archive's path, for the log line
     * @return what it says about itself
     * @throws IOException when the entry cannot be read
     */
    private ArchiveIdentity readDeclaredName(java.util.jar.JarFile jarFile, java.util.jar.JarEntry entry,
                                             File file) throws IOException {
        try (InputStream is = jarFile.getInputStream(entry);
             Reader reader = new InputStreamReader(is, StandardCharsets.UTF_8)) {
            YamlConfiguration config = PluginYmlReader.load(reader);
            String declared = config.getString("name");
            // The main: entry is read with the name, from the same parse: it is what the module loader
            // loads (#548/#549), so it identifies the module whatever the name says (#516).
            String main = config.getString("main");
            String declaredMain = main == null || main.trim().isEmpty() ? null : main;
            if (declared == null || declared.trim().isEmpty()) {
                // A plugin.yml with no name: key -- or one whose name is blank -- carries exactly as
                // much about which module this is by name as no plugin.yml at all, which is nothing
                // (gate 1, WR-01, and its completion). A blank name must never become a key either:
                // every other blank-named archive would then match it. Its main:, if any, still
                // counts (#516).
                return new ArchiveIdentity(EntryState.UNDETERMINED, null, declaredMain, null);
            }
            return new ArchiveIdentity(EntryState.NOT_THIS_MODULES, declared, declaredMain,
                    normalizeIdentifyString(config.getString("identify-string")));
        } catch (InvalidConfigurationException malformed) {
            logger.log(Level.FINE, "Malformed plugin.yml in " + file, malformed);
            return new ArchiveIdentity(EntryState.UNDETERMINED, null);
        }
    }

    /** {@code file}'s canonical path, or its absolute path when it cannot be canonicalised. */
    private String canonicalPathOf(File file) {
        try {
            return file.getCanonicalPath();
        } catch (IOException | SecurityException e) {
            logger.log(Level.FINE, "Could not canonicalise " + file, e);
            return file.getAbsolutePath();
        }
    }

    /**
     * What one entry of the modules folder is, relative to the module being uninstalled. Every
     * entry is exactly one of these, and each is decided by a positive test on the archive -- with
     * one exception, stated where it is taken: an entry the module loader itself would never load,
     * judged by the same {@code .jar} test {@code PluginManager#init} applies to this folder, is
     * state B without being opened.
     */
    private enum EntryState {
        /**
         * It is a loaded instance's own code-source JAR, or the archive opened and its
         * {@code plugin.yml} declares this module.
         */
        THIS_MODULES,
        /**
         * The archive opened and its {@code plugin.yml} declares another module, or the entry is
         * one the module loader would never load at all.
         */
        NOT_THIS_MODULES,
        /**
         * Nothing about it identifies a module: the archive would not open, the entry could not be
         * read, the {@code plugin.yml} is not valid YAML, it carries no {@code plugin.yml}, or that
         * file declares no {@code name:}. Unknown is not "no".
         */
        UNDETERMINED
    }

    PendingResult requestUninstallLocked(String name, CommandSender sender,
                                         Function<UltiToolsPlugin, File> codeSource) {
        UltiTools frame = framework.get();
        PluginManager pluginManager = frame == null ? null : frame.getPluginManager();
        if (pluginManager == null) {
            return PendingResult.reply(UpmKeys.UNINSTALL_NOT_RECORDED, string("module", name),
                    string("error", frameworkNotRunning.get()));
        }
        for (UltiToolsPlugin named : ModuleNames.find(name, pluginManager.getPluginList())) {
            File inPlugins = pluginManager.pluginsFolderJar(named);
            if (inPlugins != null) {
                return PendingResult.reply(UpmKeys.UNINSTALL_IN_PLUGINS_FOLDER,
                        string("module", named.getPluginName()), string("file", inPlugins.getAbsolutePath()));
            }
        }
        File folder = ModuleFileTransactions.modulesFolder(frame.getDataFolder());
        File[] entries;
        try {
            entries = ModuleFileTransactions.sortedByName(folder.listFiles());
        } catch (SecurityException denied) {
            return PendingResult.reply(UpmKeys.UNINSTALL_FOLDER_UNREADABLE, string("folder", folder.getAbsolutePath()));
        }
        if (entries == null && probe(folder) != Presence.ABSENT) {
            return PendingResult.reply(UpmKeys.UNINSTALL_FOLDER_UNREADABLE, string("folder", folder.getAbsolutePath()));
        }
        var archives = new java.util.LinkedHashMap<File, ArchiveIdentity>();
        for (File entry : entries == null ? new File[0] : entries) {
            archives.put(entry, readArchive(entry));
        }
        ModuleIdentity identity = resolveIdentity(name, pluginManager, folder, codeSource, archives);
        refuseIfAnotherModuleSharesTheJar(identity);
        var candidates = matchRemovalCandidates(archives, identity);
        List<File> files = candidates.files();
        refuseToTouchAnotherModulesJar(identity, files);
        identity.noteCandidates(files);
        return queueResolvedRemoval(journals.apply(frame), identity, candidates, name, sender);
    }

    private record RemovalCandidates(List<File> files, List<String> undetermined) { }

    private RemovalCandidates matchRemovalCandidates(Map<File, ArchiveIdentity> archives, ModuleIdentity identity) {
        var files = new ArrayList<File>();
        var undetermined = new ArrayList<String>();
        for (File entry : archives.keySet()) {
            switch (classify(entry, identity, archives)) {
                case THIS_MODULES -> files.add(entry);
                case UNDETERMINED -> undetermined.add(entry.getAbsolutePath());
                default -> { /* Leave unrelated entries alone. */ }
            }
        }
        return new RemovalCandidates(files, undetermined);
    }

    private PendingResult queueResolvedRemoval(ModuleFileTransactions journal, ModuleIdentity identity,
                                               RemovalCandidates candidates, String name, CommandSender sender) {
        List<File> files = candidates.files();
        UltiToolsPlugin running = identity.loaded.isEmpty() ? null : identity.loaded.getFirst();
        RemovalTarget target = removalTarget(running, files);
        String key = target.key();
        String module = target.module();
        if (identity.recorded.bystanderIds.contains(normalizeIdentifyString(key))) {
            key = null;
        }
        var removed = identity.removedModule(key);
        // Without a loaded module or a JAR the argument can only name a pending change, which queueRemoval resolves.
        if (running != null || !files.isEmpty()) {
            // The argument as typed can be another pending module's name, even if only its case differs from this one's.
            for (String requested : new java.util.LinkedHashSet<>(List.of(identity.requested, name))) {
                PendingResult refusal = journal.refuseSharedWithInstall(requested, module, normalizeIdentifyString(key),
                        removed, identity.ownNames, running == null ? files : List.of());
                if (refusal != null) {
                    return refusal;
                }
            }
        }
        return journal.queueRemoval(module == null || module.isBlank() ? name : module, key,
                target.version(), removed, files, candidates.undetermined(),
                sender, running != null);
    }

    private record RemovalTarget(String module, String key, String version) { }

    private RemovalTarget removalTarget(UltiToolsPlugin running, List<File> files) {
        if (running != null) {
            return new RemovalTarget(running.getPluginName(), running.getIdentifyString(), running.getVersion());
        }
        if (files.isEmpty()) {
            return new RemovalTarget(null, null, null);
        }
        // A copy without an identifier may sort first; the record must carry the identifier if any copy has it.
        var descriptors = files.stream().map(PluginYmlReader::readFromJarFile).toList();
        var descriptor = descriptors.stream().filter(one -> normalizeIdentifyString(one.getIdentifyString()) != null)
                .findFirst().orElse(descriptors.getFirst());
        return new RemovalTarget(descriptor.getName(), descriptor.getIdentifyString(), descriptor.getVersion());
    }

    /**
     * Moves the instances the argument names from {@code others} into {@code loaded}.
     *
     * <p>The two namespaces are asked in order, never together. A runtime-name match answers the
     * question outright: if any loaded module answers to the name that was typed, that is the
     * answer and no declared-name lookup runs beside it -- asking both at once made one module's
     * runtime name and another's declared name equally good, and unloaded both.
     *
     * <p>Only when nothing answers by runtime name is the other namespace consulted, because
     * naming a module by what its JAR declares must still work (gate 1, BL-01). If more than one
     * module answers that way, {@link NamedModules#refuseIfSeveral} refuses and names the candidates:
     * this deletes files, and a destructive command with two possible targets must stop.
     *
     * <p>This decides only between loaded modules. A match here is not final: if the argument also
     * matches another module's pending install, {@link ModuleFileTransactions#refuseSharedWithInstall}
     * refuses the uninstall before anything is queued or cancelled.
     *
     * @param requested the operator's argument
     * @param loaded    collects the instances it names
     * @param others    every loaded instance; the chosen ones are moved out of it
     * @param declared  what each instance's JAR declares
     */
    private static void chooseTargets(String requested, List<UltiToolsPlugin> loaded,
                                      List<UltiToolsPlugin> others, Map<UltiToolsPlugin, String> declared) {
        List<UltiToolsPlugin> chosen = ModuleNames.exact(requested, others, declared::get);
        loaded.addAll(chosen);
        others.removeAll(chosen);
    }

    /**
     * The arguments that {@link #chooseTargets} resolves to exactly the chosen instances, identifiers first.
     *
     * @param loaded   the chosen instances
     * @param others   every other loaded instance
     * @param declared what each instance's JAR declares
     * @return the names, possibly none
     */
    private static List<String> ownNames(List<UltiToolsPlugin> loaded, List<UltiToolsPlugin> others,
                                         Map<UltiToolsPlugin, String> declared) {
        var candidates = new java.util.LinkedHashSet<String>();
        loaded.forEach(plugin -> candidates.add(normalizeIdentifyString(plugin.getIdentifyString())));
        loaded.forEach(plugin -> candidates.add(plugin.getPluginName()));
        loaded.forEach(plugin -> candidates.add(declared.get(plugin)));
        candidates.removeIf(name -> name == null || name.isBlank());
        var names = new ArrayList<String>();
        for (String name : candidates) {
            var all = new ArrayList<>(loaded);
            all.addAll(others);
            if (Set.copyOf(ModuleNames.exact(name, all, declared::get)).equals(Set.copyOf(loaded))) {
                names.add(name);
            }
        }
        return names;
    }

    /** One loaded module or one JAR that is not loaded; the identifier is empty if it declares none. */
    private record Named(String identifier, List<String> names, String main, boolean loaded, File jar) {
        /**
         * One main class is one module (#516); otherwise the identifier and a name must both agree.
         * Two loaded modules with different names always run as two.
         */
        private boolean isSameModule(Named other) {
            boolean sameIdentifier = identifier.equals(other.identifier);
            if (loaded && other.loaded) {
                return sameIdentifier && names.equals(other.names);
            }
            return main != null && main.equals(other.main)
                    || sameIdentifier && names.stream().anyMatch(other.names::contains);
        }
    }

    /**
     * What an argument can name: the loaded modules, and the entries of the modules folder that are none of their JARs.
     * {@link Named#isSameModule} tells one module from another.
     */
    private record NamedModules(List<UltiToolsPlugin> loaded, Map<UltiToolsPlugin, File> jars,
                                Map<UltiToolsPlugin, String> declared, Map<File, ArchiveIdentity> unloaded,
                                Function<UltiToolsPlugin, String> mainClassOf) {

        private List<Named> matches(String requested) {
            var found = new ArrayList<Named>();
            for (UltiToolsPlugin module : ModuleNames.exact(requested, loaded, declared::get)) {
                found.add(new Named(java.util.Objects.requireNonNullElse(ModuleNames.identifierOf(module), ""),
                        java.util.stream.Stream.of(module.getPluginName(), declared.get(module))
                                .filter(java.util.Objects::nonNull).distinct().toList(),
                        mainClassOf.apply(module), true, jars.get(module)));
            }
            unloaded.forEach((file, archive) -> {
                if (archive.answersTo(requested)) {
                    found.add(new Named(java.util.Objects.requireNonNullElse(archive.identifier, ""),
                            List.of(archive.declaredName), archive.declaredMain, false, file));
                }
            });
            return found;
        }

        /** What the argument names, one list for each module. */
        private List<List<Named>> modules(String requested) {
            var modules = new ArrayList<List<Named>>();
            for (Named one : matches(requested)) {
                modules.stream().filter(module -> module.stream().anyMatch(one::isSameModule)).findFirst().orElseGet(() -> {
                    modules.add(new ArrayList<>());
                    return modules.getLast();
                }).add(one);
            }
            // JARs without an identifier are copies of the one other module that has their name.
            for (int index = 0; index < 2 && modules.size() == 2; index++) {
                List<Named> copies = modules.get(index);
                List<Named> module = modules.get(1 - index);
                if (copies.stream().allMatch(one -> !one.loaded && one.identifier.isEmpty())
                        && module.stream().anyMatch(one -> one.names.contains(copies.getFirst().names.getFirst()))) {
                    module.addAll(copies);
                    return List.of(module);
                }
            }
            return modules;
        }

        /** The argument, or the one installed name that differs from it only in case if nothing matches it exactly. */
        private String spelled(String argument) {
            if (!matches(argument).isEmpty()) {
                return argument;
            }
            Set<String> names = ModuleNames.spellings(argument, loaded, declared::get);
            unloaded.values().stream().map(ArchiveIdentity::declaredName).filter(argument::equalsIgnoreCase).forEach(names::add);
            if (names.size() > 1) {
                throw several(argument, names, names, List.of());
            }
            return names.isEmpty() ? argument : names.iterator().next();
        }

        /** Refuses an argument that names several modules, whether they are loaded or not (#1958). */
        private void refuseIfSeveral(String requested) {
            List<List<Named>> modules = modules(requested);
            if (modules.size() < 2) {
                return;
            }
            var labels = new java.util.TreeSet<String>();
            var arguments = new java.util.TreeSet<String>();
            var withoutCommand = new java.util.TreeSet<String>();
            for (List<Named> module : modules) {
                Set<String> names = new java.util.LinkedHashSet<>();
                module.forEach(one -> names.addAll(one.names));
                module.forEach(one -> names.add(one.identifier));
                names.remove("");
                String files = module.stream().filter(one -> one.jar != null).map(one -> one.jar.getName())
                        .collect(Collectors.joining(", "));
                String label = String.join(" / ", names) + (files.isEmpty() ? "" : " (" + files + ")");
                labels.add(label);
                // A name that selects this module alone, if possible not one that differs from the argument in case only.
                names.stream().filter(name -> modules(name).size() == 1 && module.contains(modules(name).getFirst().getFirst()))
                        .min(java.util.Comparator.comparing(requested::equalsIgnoreCase))
                        .ifPresentOrElse(arguments::add, () -> withoutCommand.add(label));
            }
            throw several(requested, labels, arguments, withoutCommand);
        }

        private static UninstallRefusedException several(String requested, java.util.Collection<String> modules,
                                                         java.util.Collection<String> arguments,
                                                         java.util.Collection<String> withoutCommand) {
            String matching = String.join(", ", modules);
            String commands = arguments.stream().map(name -> "/upm uninstall " + StringArgumentType.escapeIfRequired(name))
                    .collect(Collectors.joining(", "));
            return new UninstallRefusedException("Refusing to uninstall " + requested + ": it matches several modules ("
                    + matching + "); nothing was changed.", commands.isEmpty() ? UpmKeys.UNINSTALL_REFUSED_SEVERAL_NO_COMMAND
                    : withoutCommand.isEmpty() ? UpmKeys.UNINSTALL_REFUSED_SEVERAL : UpmKeys.UNINSTALL_REFUSED_SEVERAL_PARTIAL,
                    string("module", requested), string("modules", matching), string("uninstall_commands", commands),
                    string("without_command", String.join(", ", withoutCommand)));
        }
    }

    /**
     * Everything later decisions need about which module this is, resolved once.
     *
     * <p>Two identity namespaces meet here and are reconciled in this one place: a module's runtime
     * name ({@code getPluginName()}, which {@code UltiToolsPlugin(String pluginName, ...)} takes as
     * an argument) and the name a JAR's {@code plugin.yml} declares. Gate 1's two blockers were
     * both a comparison of a name from one space against a name from the other; after this
     * resolution no code path compares across them -- entries are matched against {@link #keys},
     * and loaded instances were already found by both.
     */
    private static final class ModuleIdentity {
        private final String requested;
        private final List<UltiToolsPlugin> loaded;
        /** The arguments that select exactly {@link #loaded} among the loaded modules. */
        private final List<String> ownNames;
        private final Set<String> ownJars;
        private final Set<String> keys;
        /** Every name a copy of the module can declare, and the names of the other loaded modules. */
        private final Set<String> names;
        private final Set<String> otherNames;
        private final Set<String> bystanderJars;
        private final Map<String, String> bystanderOf;
        private final boolean someCodeSourceUnknown;
        /** What the module loader and the loaded instances recorded about the targets (#516, round 10). */
        private final Recorded recorded;
        /**
         * The file names of the entries the folder scan identified as this module's, collected as
         * the directory scan identifies them for the pending removal.
         */
        private final List<String> removedJarNames = new ArrayList<>();

        @SuppressWarnings("PMD.ExcessiveParameterList") // one resolution's result, built in one place
        private ModuleIdentity(String requested, List<UltiToolsPlugin> loaded, List<String> ownNames, Set<String> ownJars,
                               Set<String> keys, Set<String> names, Set<String> otherNames, Recorded recorded, Set<String> bystanderJars,
                               Map<String, String> bystanderOf, boolean someCodeSourceUnknown) {
            this.requested = requested;
            this.recorded = recorded;
            this.loaded = loaded;
            this.ownNames = ownNames;
            this.ownJars = ownJars;
            this.keys = keys;
            this.names = names;
            this.otherNames = otherNames;
            this.bystanderJars = bystanderJars;
            this.bystanderOf = bystanderOf;
            this.someCodeSourceUnknown = someCodeSourceUnknown;
        }

        /** Whether an entry has one of the module's names and is no JAR that another loaded module came from. */
        private boolean mayBeACopy(String declaredName, String path) {
            return names.contains(declaredName) && !bystanderJars.contains(path);
        }

        /**
         * Notes the entries the folder scan identified as this module's, before anything is deleted.
         *
         * @param jars the entries
         */
        private void noteCandidates(List<File> jars) {
            for (File jar : jars) {
                removedJarNames.add(jar.getName());
            }
        }

        /**
         * The uninstalled module in every form an update transaction can name it by, for the
         * cancellation (round-10 review): the unloaded instances' identify-strings and runtime
         * names, the name keys, the JARs they were loaded from, the JARs the start-up scan recorded
         * as declaring their main class, and the entries the folder scan identified. Everything
         * except the last is known before the folder is touched, so it holds whatever the folder
         * then does.
         *
         * @return the removed module
         */
        private ModuleFileTransactions.RemovedModule removedModule(String key) {
            List<String> names = new ArrayList<>(keys);
            names.addAll(recorded.runtimeNames);
            List<String> jarNames = new ArrayList<>(recorded.jarNames);
            jarNames.addAll(removedJarNames);
            List<String> ids = new ArrayList<>(recorded.identifyStrings);
            if (key != null) {
                ids.add(key);
            } else if (ids.isEmpty() && loaded.isEmpty() && jarNames.isEmpty()
                    && !recorded.bystanderIds.contains(normalizeIdentifyString(requested))) {
                return new ModuleFileTransactions.RemovedModule(requested);
            }
            return new ModuleFileTransactions.RemovedModule(ids, names, jarNames);
        }
    }

    /**
     * What the module loader and the loaded instances say about an uninstall's targets, read before
     * anything is unloaded.
     */
    private static final class Recorded {
        /**
         * The targets' main classes as the loader recorded them, less any another loaded module also
         * has: an entry whose {@code plugin.yml} declares one of them is a JAR the loader would load
         * this module from again (#516).
         */
        private final Set<String> mainClasses;
        /** The file names of the targets' code-source JARs and of every JAR recorded as declaring their main class. */
        private final Set<String> jarNames;
        /** The targets' identify-strings, normalised, less any another loaded module also reports. */
        private final List<String> identifyStrings;
        /** The targets' runtime names, less any another loaded module also answers to. */
        private final Set<String> runtimeNames;
        private final Set<String> bystanderIds;

        private Recorded(Set<String> mainClasses, Set<String> jarNames, List<String> identifyStrings,
                         Set<String> runtimeNames, Set<String> bystanderIds) {
            this.mainClasses = mainClasses;
            this.jarNames = jarNames;
            this.identifyStrings = identifyStrings;
            this.runtimeNames = runtimeNames;
            this.bystanderIds = bystanderIds;
        }
    }

    /**
     * Resolves the operator's argument into the one identity every later decision reads.
     *
     * <p>Argument to loaded instances: an instance matches when its runtime name is the argument,
     * <em>or</em> when the JAR it was loaded from declares that name -- the second half is gate 1's
     * BL-01, where naming a module by what its JAR declares deleted the JAR of a module that was
     * left running.
     *
     * <p>Instances to keys: what their own JARs declare, plus the argument. A key another loaded
     * module owns -- its runtime name, or what its own JAR declares -- is dropped, which is gate
     * 1's BL-02: a name lifted off one module's JAR is not safe as a global key. Those modules'
     * JARs are also remembered, because no decision may end in deleting one of them.
     *
     * <p>With nothing loaded, the argument is the only key there is, and that is recorded.
     *
     * @param argument      the operator's argument
     * @param pluginManager the manager that owns the plugin list
     * @param modulesFolder the modules folder used for the same removal request
     * @param codeSource    how to ask a loaded module which JAR it came from
     * @param archives      what each entry of the modules folder declares
     * @return the resolved identity
     */
    private ModuleIdentity resolveIdentity(String argument, PluginManager pluginManager, File modulesFolder,
                                           Function<UltiToolsPlugin, File> codeSource,
                                           Map<File, ArchiveIdentity> archives) {
        List<UltiToolsPlugin> loaded = new ArrayList<>();
        List<UltiToolsPlugin> others = new ArrayList<>();
        Map<UltiToolsPlugin, File> jars = new java.util.LinkedHashMap<>();
        Map<UltiToolsPlugin, String> declared = new java.util.LinkedHashMap<>();
        java.util.concurrent.atomic.AtomicBoolean unknown = new java.util.concurrent.atomic.AtomicBoolean();
        readLoadedModules(pluginManager, codeSource, others, jars, declared, unknown);
        var named = new NamedModules(List.copyOf(others), jars, declared, new java.util.LinkedHashMap<>(archives),
                plugin -> pluginManager.getModuleJarIndex() == null ? null : pluginManager.getModuleJarIndex().mainClassOf(plugin));
        Set<String> loadedJars = new java.util.HashSet<>();
        jars.values().stream().filter(java.util.Objects::nonNull).map(this::canonicalPathOf).forEach(loadedJars::add);
        named.unloaded.keySet().removeIf(file -> loadedJars.contains(canonicalPathOf(file)));
        String requested = named.spelled(argument);
        chooseTargets(requested, loaded, others, declared);
        named.refuseIfSeveral(requested);
        Set<String> ownJars = new java.util.HashSet<>();
        Set<String> keys = new java.util.LinkedHashSet<>();
        keys.add(requested);
        for (UltiToolsPlugin plugin : loaded) {
            File jar = jars.get(plugin);
            if (jar != null) {
                ownJars.add(canonicalPathOf(jar));
            }
            keys.add(plugin.getPluginName());
            if (declared.get(plugin) != null) {
                keys.add(declared.get(plugin));
            }
        }
        Set<String> names = new java.util.HashSet<>(keys);
        archives.values().stream().filter(archive -> loaded.isEmpty() && archive.answersTo(requested))
                .forEach(archive -> names.add(archive.declaredName));
        Set<String> otherNames = new java.util.HashSet<>();
        Set<String> bystanderJars = new java.util.HashSet<>();
        Map<String, String> bystanderOf = new java.util.HashMap<>();
        for (UltiToolsPlugin plugin : others) {
            File jar = jars.get(plugin);
            if (jar != null) {
                String path = canonicalPathOf(jar);
                bystanderJars.add(path);
                bystanderOf.put(path, plugin.getPluginName());
            }
            // A key another loaded module owns is not this module's to match on (gate 1, BL-02).
            keys.remove(plugin.getPluginName());
            keys.remove(declared.get(plugin));
            otherNames.add(plugin.getPluginName());
            otherNames.add(declared.get(plugin));
        }
        // No re-adding what the loop above dropped: a key another loaded module owns stays dropped
        // even when it was the argument itself. The target's own JAR is still found through its
        // code source, and matching other entries on a name a running module answers to would take
        // that module's JAR (gate 1, BL-02).
        return new ModuleIdentity(requested, loaded, ownNames(loaded, others, declared), ownJars, keys, names, otherNames,
                recordedOf(pluginManager, loaded, others, ownJars, modulesFolder),
                bystanderJars, bystanderOf, unknown.get());
    }

    /**
     * What the loader recorded about the targets (#516) and what they report about themselves, read
     * before they are unloaded.
     *
     * @param pluginManager the manager whose start-up scan recorded them
     * @param targets       the loaded instances this uninstall targets
     * @param others        every other loaded instance
     * @param ownJars       the canonical paths of the targets' code-source JARs
     * @param modulesFolder the modules folder used for the same removal request
     * @return the record
     */
    private Recorded recordedOf(PluginManager pluginManager, List<UltiToolsPlugin> targets,
                                List<UltiToolsPlugin> others, Set<String> ownJars, File modulesFolder) {
        Set<String> mainClasses = mainClassesOf(pluginManager, targets, others);
        Set<String> jarNames = new java.util.HashSet<>();
        String modulesFolderPath = canonicalPathOf(modulesFolder);
        for (String path : ownJars) {
            // Only a JAR directly in the modules folder can be an update's old JAR, and a cancellation
            // matches JARs by file name: an external code source's name could be an unrelated module
            // JAR's in the modules folder (Codex round 16).
            File jar = new File(path);
            if (jar.getParentFile() != null && modulesFolderPath.equals(jar.getParentFile().getPath())) {
                jarNames.add(jar.getName());
            }
        }
        ModuleJarIndex index = pluginManager.getModuleJarIndex();
        if (index != null) {
            for (String mainClass : mainClasses) {
                for (File jar : index.jarsDeclaring(mainClass)) {
                    jarNames.add(jar.getName());
                }
            }
        }
        // An identify-string or runtime name another loaded module also has is not this module's to
        // match on -- the exclusion the name keys and main classes get (gate 1, BL-02). Every form a
        // RemovedModule carries is excluded this way: keys and main classes where they are built,
        // identify-strings and runtime names here; JAR names need none, since a JAR another loaded
        // module came from is refused before anything is unloaded (17-44 gate 1, reviewer A).
        Set<String> identifyStrings = new java.util.LinkedHashSet<>();
        Set<String> runtimeNames = new java.util.LinkedHashSet<>();
        for (UltiToolsPlugin plugin : targets) {
            addNormalized(identifyStrings, plugin.getIdentifyString());
            runtimeNames.add(plugin.getPluginName());
        }
        Set<String> bystanderIds = new java.util.HashSet<>();
        for (UltiToolsPlugin plugin : others) {
            addNormalized(bystanderIds, plugin.getIdentifyString());
            runtimeNames.remove(plugin.getPluginName());
        }
        identifyStrings.removeAll(bystanderIds);
        return new Recorded(mainClasses, jarNames, new ArrayList<>(identifyStrings), runtimeNames, bystanderIds);
    }

    /** Adds {@code identifyString}, normalised, unless it is absent or blank. */
    private static void addNormalized(Set<String> into, String identifyString) {
        String key = normalizeIdentifyString(identifyString);
        if (key != null) {
            into.add(key);
        }
    }

    /**
     * The main classes the module loader recorded for the targets, less every one another loaded
     * module also has (#516) -- the same exclusion the name keys get (gate 1, BL-02).
     *
     * @param pluginManager the manager whose start-up scan recorded them
     * @param targets       the loaded instances this uninstall targets
     * @param others        every other loaded instance
     * @return the main classes an entry is matched on
     */
    private static Set<String> mainClassesOf(PluginManager pluginManager, List<UltiToolsPlugin> targets,
                                             List<UltiToolsPlugin> others) {
        ModuleJarIndex index = pluginManager.getModuleJarIndex();
        Set<String> mainClasses = new java.util.HashSet<>();
        if (index == null) {
            return mainClasses;
        }
        for (UltiToolsPlugin plugin : targets) {
            mainClasses.add(index.mainClassOf(plugin));
        }
        for (UltiToolsPlugin plugin : others) {
            mainClasses.remove(index.mainClassOf(plugin));
        }
        return mainClasses;
    }

    /**
     * Reads every loaded module once: which JAR it came from, and what that JAR declares.
     *
     * <p>Read before anything is unloaded: afterwards the instance and its class loader may be
     * gone, and with them the only authoritative answer to "which JAR is this module's". Which of
     * them the argument names is decided afterwards, by {@link #chooseTargets}.
     *
     * @param pluginManager the manager that owns the plugin list
     * @param codeSource    how to ask a loaded module which JAR it came from
     * @param others        collects every loaded instance, before any is chosen as a target
     * @param jars          collects each instance's code-source JAR
     * @param declared      collects what each instance's JAR declares
     * @param someUnknown   set when some instance's code source could not be determined at all
     */
    private void readLoadedModules(PluginManager pluginManager,
                                   Function<UltiToolsPlugin, File> codeSource,
                                   List<UltiToolsPlugin> others, Map<UltiToolsPlugin, File> jars,
                                   Map<UltiToolsPlugin, String> declared,
                                   java.util.concurrent.atomic.AtomicBoolean someUnknown) {
        for (UltiToolsPlugin plugin : pluginManager.getPluginList()) {
            File location = codeSource.apply(plugin);
            if (location == null) {
                // Not "it has no JAR": the question could not be answered, and while that holds any
                // entry matched only by a name might be this running module's own JAR.
                someUnknown.set(true);
            }
            // A directory is an exploded checkout: no JAR of this module is in the folder, which is
            // an answer rather than an absence of one.
            File jar = location == null || probeFollowingLinks(location) == Presence.DIRECTORY ? null : location;
            jars.put(plugin, jar);
            String name = jar == null ? null : readArchive(jar).declaredName;
            declared.put(plugin, name);
            others.add(plugin);
        }
    }

    private static void refuseIfAnotherModuleSharesTheJar(ModuleIdentity identity) {
        for (String jar : identity.ownJars) {
            if (identity.bystanderJars.contains(jar)) {
                throw new UninstallRefusedException("Refusing to uninstall " + identity.requested + ": "
                        + jar + " is also the JAR module " + identity.bystanderOf.get(jar)
                        + " is loaded from; nothing was changed.", UpmKeys.UNINSTALL_REFUSED_SHARED_JAR,
                        string("module", identity.requested), string("file", jar),
                        string("other", text(identity.bystanderOf.get(jar))));
            }
        }
    }

    /**
     * The invariant, checked immediately before anything is deleted: no JAR another loaded module
     * was loaded from may be removed, whatever decided to get here.
     *
     * <p>Gate 1's BL-02 was a bystander module losing its JAR because a name lifted off the
     * target's JAR became the match key. Resolution no longer produces such a key, and this is the
     * guard at the point of destruction for every other way it could happen. It fires before the
     * first delete, so nothing is half-done when it does.
     *
     * @param identity the resolved identity, carrying the other loaded modules' JARs
     * @param toDelete the entries about to be deleted
     */
    private void refuseToTouchAnotherModulesJar(ModuleIdentity identity, List<File> toDelete) {
        for (File file : toDelete) {
            String path = canonicalPathOf(file);
            if (identity.bystanderJars.contains(path)) {
                throw new UninstallRefusedException("Refusing to uninstall " + identity.requested + ": "
                        + file.getAbsolutePath() + " is the JAR module " + identity.bystanderOf.get(path)
                        + " is loaded from; nothing was changed.", UpmKeys.UNINSTALL_REFUSED_SHARED_JAR,
                        string("module", identity.requested), string("file", file.getAbsolutePath()),
                        string("other", text(identity.bystanderOf.get(path))));
            }
        }
    }

    /**
     * Which {@link EntryState} an entry of the modules folder is in.
     *
     * <p>The loaded instance's own code-source JAR is state A whatever it declares -- the module
     * itself said where it came from. Otherwise the archive is read once ({@link #readArchive}):
     * an entry the module loader would never load, and one declaring a module that is not this
     * one, are state B; one that declares a key this identity owns is state A; and one that says
     * nothing about itself -- would not open, cannot be parsed, carries no {@code plugin.yml} or
     * no {@code name:} -- is state C.
     *
     * @param file     the entry
     * @param identity the resolved identity, whose keys and own JARs decide this
     * @param archives what each entry of the folder declares
     * @return the state it is in
     */
    private EntryState classify(File file, ModuleIdentity identity, Map<File, ArchiveIdentity> archives) {
        try {
            if (identity.ownJars.contains(canonicalPathOf(file))) {
                // The module itself said this is where it came from. Nothing a file declares, or
                // fails to declare, outranks that.
                return EntryState.THIS_MODULES;
            }
            ArchiveIdentity archive = archives.get(file);
            if (archive.declaredMain != null && identity.recorded.mainClasses.contains(archive.declaredMain)) {
                return byDeclaredMainClass(identity);
            }
            if (!archive.declaresAName()) {
                return archive.state;
            }
            if (!identity.mayBeACopy(archive.declaredName, canonicalPathOf(file))) {
                return EntryState.NOT_THIS_MODULES;
            }
            EntryState byIdentifier = byIdentifier(archive, identity, archives);
            if (byIdentifier == EntryState.THIS_MODULES && identity.someCodeSourceUnknown) {
                // A loaded module's own JAR could not be determined, so this entry may be that
                // module's rather than the target's. Deleting it on a name alone would take a
                // running module's JAR; it is reported as what it is instead.
                return EntryState.UNDETERMINED;
            }
            return byIdentifier;
        } catch (SecurityException denied) {
            // Even a type probe can be refused by a policy. A refusal answers nothing about what
            // the entry is, which is state C.
            logger.log(Level.FINE, "Could not examine " + file + " while uninstalling "
                    + identity.requested, denied);
            return EntryState.UNDETERMINED;
        }
    }

    /**
     * The state of an entry that shares a name with the module: another identifier makes it another module (#1958).
     * Without one, it is a copy of this module unless another module shares the name too.
     */
    private EntryState byIdentifier(ArchiveIdentity archive, ModuleIdentity identity, Map<File, ArchiveIdentity> archives) {
        if (identity.loaded.isEmpty() && archive.answersTo(identity.requested)) {
            return EntryState.THIS_MODULES; // The argument was checked to name one module only.
        }
        boolean shared = identity.otherNames.contains(archive.declaredName);
        Set<String> own = identifiersOf(identity, archives);
        if (shared) {
            own.removeAll(identity.recorded.bystanderIds);
        }
        if (archive.identifier != null && !own.isEmpty()) {
            return own.contains(archive.identifier) ? EntryState.THIS_MODULES : EntryState.NOT_THIS_MODULES;
        }
        return shared || archives.values().stream().filter(other -> archive.declaredName.equals(other.declaredName))
                .anyMatch(other -> other.identifier != null && !own.contains(other.identifier))
                ? EntryState.UNDETERMINED : EntryState.THIS_MODULES;
    }

    /** The identifiers that the module reports or its JARs declare. */
    private Set<String> identifiersOf(ModuleIdentity identity, Map<File, ArchiveIdentity> archives) {
        Set<String> own = new java.util.HashSet<>();
        identity.loaded.forEach(module -> addNormalized(own, module.getIdentifyString()));
        archives.forEach((file, archive) -> {
            if (identity.loaded.isEmpty() ? archive.answersTo(identity.requested) : identity.ownJars.contains(canonicalPathOf(file))) {
                addNormalized(own, archive.identifier);
            }
        });
        return own;
    }

    /**
     * An entry whose {@code plugin.yml} declares one of the targets' main classes: the module loader
     * loads exactly the class {@code main:} names (#548/#549), so after a restart this file loads the
     * module the operator removed (#516). The same caution as a name match applies: while some loaded
     * module's own JAR could not be determined, the entry may be that module's, and is reported.
     *
     * @param identity the resolved identity
     * @return the entry's state
     */
    private static EntryState byDeclaredMainClass(ModuleIdentity identity) {
        return identity.someCodeSourceUnknown ? EntryState.UNDETERMINED : EntryState.THIS_MODULES;
    }

}
