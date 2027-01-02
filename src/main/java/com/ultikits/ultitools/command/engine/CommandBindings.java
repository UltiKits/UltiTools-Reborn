package com.ultikits.ultitools.command.engine;

import com.google.common.base.Equivalence;
import com.ultikits.ultitools.command.BrigadierCommand;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.mojang.brigadier.tree.RootCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;

/** Separates lifecycle-registered shapes from live module instances. */
final class CommandBindings {
    private final Map<String, Binding> candidates = new LinkedHashMap<>();
    private final Map<String, Binding> active = new ConcurrentHashMap<>();
    /** Copies that are being replaced, with their commands. These stay active until the copy is unbound. */
    private final Map<Object, List<Binding>> leaving = new IdentityHashMap<>();
    private final Map<String, String> delivered = new LinkedHashMap<>();
    private volatile Map<CommandNode<CommandSourceStack>, Registration> registeredNodes = Map.of();
    /** Both are emptied by the first commands event. */
    private final Map<Object, Manual> manual = new IdentityHashMap<>();
    private final Set<Object> offered = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Logger logger;
    private final Runnable updatePlayers;
    private volatile RootCommandNode<CommandSourceStack> commandRoot;
    private boolean initialComplete;

    CommandBindings(Logger logger, Runnable updatePlayers) {
        this.logger = logger;
        this.updatePlayers = updatePlayers;
    }

    synchronized boolean bind(Object owner, String ownerName, Object instance, CompiledCommand command) {
        return bind(owner, ownerName, instance, command, null);
    }

    synchronized boolean bind(Object owner, String ownerName, Object instance, CompiledCommand command, FrameworkReplies replies) {
        if (!initialComplete) offered.add(instance);
        Binding holder = rootHolder(owner, instance, command);
        if (holder != null) {
            logger.severe(new Diagnostic(ErrorCode.COMMAND_LABEL_ALREADY_OWNED,
                    "Command /" + command.label() + " from " + subject(ownerName, instance)
                            + " conflicts with " + subject(holder.ownerName(), holder.instance())
                            + "; rejected.").render());
            return false;
        }
        takeAliasFromSiblings(command.label(), owner, ownerName, instance);
        // A container rescan can revisit a live bean while adding another command.
        // Keep its parser and callbacks together until the owner actually unregisters it.
        Binding current = active.get(command.label());
        if (instance instanceof BrigadierCommand && current != null
                && current.owner() == owner && current.instance() == instance
                && HandWrittenCommands.hasCustomParser(current.command().tree())
                && HandWrittenCommands.hasCustomParser(command.tree())) {
            candidates.putIfAbsent(command.label(), current);
            return true;
        }
        Binding binding = new Binding(owner, ownerName, instance,
                withoutTakenAliases(ownerName, instance, command), replies);
        candidates.put(command.label(), binding);
        // A copy that is being replaced keeps answering until it is unbound.
        if (current == null || !leaving.containsKey(current.owner())) {
            activate(command.label());
            if (active.containsKey(command.label())) updatePlayers.run();
        }
        return true;
    }

    /** Lets the command that holds the label answer it, in one step for a concurrent {@link #find}. */
    private void activate(String label) {
        Binding binding = candidates.get(label);
        if (binding != null && binding.command().signature().equals(delivered.get(label))) {
            active.put(label, binding);
        } else {
            active.remove(label);
            if (binding != null && initialComplete) warnDeferred(binding);
        }
    }

    /**
     * Frees the labels of a copy that is being replaced, so that its replacement can register them. The copy's
     * commands keep answering until {@link #unbind}, which hands each label over to the replacement.
     *
     * @return the action that gives the copy its labels back when the replacement does not start
     */
    synchronized Runnable releaseForSupersede(Object owner) {
        List<Binding> released = candidates.values().stream().filter(entry -> sameOwner(owner, entry.owner())).toList();
        released.forEach(entry -> candidates.remove(entry.command().label()));
        leaving.put(owner, released);
        return () -> reclaim(owner);
    }

    private synchronized void reclaim(Object owner) {
        List<Binding> released = leaving.remove(owner);
        if (released == null) return;
        for (Binding entry : released) {
            // Another owner can have taken a label in the meantime. It keeps it.
            if (!bind(entry.owner(), entry.ownerName(), entry.instance(), entry.command(), entry.replies())) {
                activate(entry.command().label());
            }
        }
    }

    /** Finds the command that keeps this one from using its root label, or null. */
    private Binding rootHolder(Object owner, Object instance, CompiledCommand command) {
        String root = command.label();
        for (Binding previous : candidates.values()) {
            boolean sibling = sameOwner(owner, previous.owner());
            boolean sameRoot = previous.command().label().equals(root);
            // Rescans register the same instance again.
            if (sibling ? sameRoot && !Equivalence.identity().equivalent(instance, previous.instance())
                    : labels(previous.command()).contains(root)) {
                return previous;
            }
        }
        return null;
    }

    /** Paper lets a root replace an alias, so the sibling gives its alias up to the new root. */
    private void takeAliasFromSiblings(String root, Object owner, String ownerName, Object instance) {
        for (Map.Entry<String, Binding> entry : candidates.entrySet()) {
            Binding previous = entry.getValue();
            CompiledCommand command = previous.command();
            if (sameOwner(owner, previous.owner()) && !command.label().equals(root)
                    && command.aliases().contains(root)) {
                warnAliasDropped(root, command, subject(previous.ownerName(), previous.instance()),
                        subject(ownerName, instance));
                List<String> kept = command.aliases().stream().filter(alias -> !alias.equals(root)).toList();
                entry.setValue(new Binding(previous.owner(), previous.ownerName(), previous.instance(),
                        withAliases(command, kept), previous.replies()));
            }
        }
    }

    /** The signature stays unchanged, so a reloaded owner still matches the tree that Paper holds. */
    private static CompiledCommand withAliases(CompiledCommand command, List<String> aliases) {
        return new CompiledCommand(command.label(), aliases, command.description(), command.tree(), command.signature());
    }

    private CompiledCommand withoutTakenAliases(String ownerName, Object instance, CompiledCommand command) {
        List<String> free = new ArrayList<>(command.aliases());
        for (Binding previous : candidates.values()) {
            if (previous.command().label().equals(command.label())) continue;
            for (String label : labels(previous.command())) {
                if (free.removeIf(label::equals)) {
                    warnAliasDropped(label, command, subject(ownerName, instance),
                            subject(previous.ownerName(), previous.instance()));
                }
            }
        }
        return withAliases(command, free);
    }

    private void warnAliasDropped(String alias, CompiledCommand command, String loser, String holder) {
        logger.warning(new Diagnostic(ErrorCode.COMMAND_LABEL_ALREADY_OWNED,
                "Alias /" + alias + " of /" + command.label() + " from " + loser + " is already used by " + holder
                        + "; the alias was dropped and /" + command.label() + " still works.").render());
    }

    /** Remembers an executor that a scan skipped because its author registers it by hand. */
    synchronized void expectManualRegistration(Object owner, String ownerName, Object instance, String label) {
        if (!initialComplete) manual.put(instance, new Manual(owner, subject(ownerName, instance), label));
    }

    private void reportUnregisteredManualCommands() {
        manual.keySet().removeAll(offered);
        // The owner can also have registered the label itself, for example with a BrigadierCommand around the executor.
        manual.values().removeIf(entry -> {
            Binding holder = candidates.get(entry.label());
            return holder != null && sameOwner(entry.owner(), holder.owner());
        });
        if (!manual.isEmpty()) {
            logger.info("These command executors are marked manualRegister = true and were not registered during "
                    + "start-up, so their commands do not exist: "
                    + manual.values().stream().map(Manual::subject).sorted().collect(Collectors.joining(", "))
                    + ". A module registers one with CommandManager#register; a connected plugin has to remove "
                    + "manualRegister.");
        }
        manual.clear();
        offered.clear();
    }

    private void reportReplacedVanillaCommands(Binding binding, Set<String> registered) {
        if (commandRoot == null) return;
        for (String label : labels(binding.command())) {
            // Paper keeps every vanilla command under its namespaced label.
            if (registered.contains(label) && commandRoot.getChild("minecraft:" + label) != null) {
                logger.info("Command /" + label + " from " + subject(binding.ownerName(), binding.instance())
                        + " replaces the vanilla command, which is still available as /minecraft:" + label + ".");
            }
        }
    }

    private static List<String> labels(CompiledCommand command) {
        List<String> labels = new ArrayList<>(command.aliases());
        labels.add(command.label());
        return labels;
    }

    private void warnDeferred(Binding binding) {
        logger.warning(new Diagnostic(ErrorCode.COMMAND_REGISTRATION_DEFERRED,
                "Command /" + binding.command().label() + " from " + subject(binding.ownerName(), binding.instance())
                        + " was registered after start-up and will stay inactive until the next Paper command lifecycle.")
                .render());
    }

    private static String subject(String ownerName, Object instance) {
        return ownerName + " (" + instance.getClass().getName() + ")";
    }

    // Name tokens compare by value. Host instances are distinct even if their equals methods agree.
    private static boolean sameOwner(Object owner, Object other) {
        return owner instanceof String name ? name.equals(other) : Equivalence.identity().equivalent(owner, other);
    }

    synchronized void unbind(Object owner) {
        manual.values().removeIf(entry -> sameOwner(owner, entry.owner()));
        leaving.remove(owner);
        List<String> labels = active.entrySet().stream()
                .filter(entry -> sameOwner(owner, entry.getValue().owner())).map(Map.Entry::getKey).toList();
        boolean changed = candidates.values().removeIf(entry -> sameOwner(owner, entry.owner()));
        labels.forEach(this::activate);
        if (changed || !labels.isEmpty()) updatePlayers.run();
    }

    synchronized void clear() {
        commandRoot = null;
        registeredNodes = Map.of();
        candidates.clear();
        active.clear();
        leaving.clear();
        manual.clear();
        offered.clear();
        updatePlayers.run();
    }

    Binding find(String label) { return active.get(label); }

    private record Registration(String primary, CommandNode<CommandSourceStack> root, String path) { }

    private static void indexLiterals(Map<CommandNode<CommandSourceStack>, Registration> nodes,
            CommandNode<CommandSourceStack> node, Registration registration) {
        if (!(node instanceof LiteralCommandNode<?>) || nodes.putIfAbsent(node, registration) != null) return;
        // Only literal paths can be recovered without inventing argument values.
        for (var child : node.getChildren()) {
            indexLiterals(nodes, child, new Registration(registration.primary(), registration.root(),
                    registration.path() + " " + child.getName()));
        }
    }

    record ReplyTarget(FrameworkReplies replies, String input) { }

    ReplyTarget replyTarget(String input, CommandSourceStack source) {
        var root = commandRoot;
        if (root == null) return null;
        var nodes = registeredNodes;
        String currentInput = input;
        do {
            // Paper exposes the live roots through getChild, not Brigadier's local literal map.
            var outer = root.getChild(currentInput.split("\\s+", 2)[0]);
            if (!(outer instanceof LiteralCommandNode<?>)) return null;
            var registration = nodes.get(outer);
            if (registration != null && registration.root() == outer) {
                var binding = find(registration.primary());
                return binding == null || binding.replies() == null ? null : new ReplyTarget(binding.replies(), currentInput);
            }
            currentInput = redirectedInput(root, nodes, outer, currentInput, source);
        } while (currentInput != null);
        return null;
    }

    private static String redirectedInput(RootCommandNode<CommandSourceStack> root,
            Map<CommandNode<CommandSourceStack>, Registration> nodes, CommandNode<CommandSourceStack> outer,
            String input, CommandSourceStack source) {
        if (!hasRedirect(outer)) return null;
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        dispatcher.getRoot().addChild(outer);
        var context = dispatcher.parse(input, source).getContext();
        var target = context.getLastChild();
        if (target == context) return null;
        int start = target.getRange().getStart();
        if (target.getRootNode() == root) return input.substring(start);
        var destination = nodes.get(target.getRootNode());
        if (destination == null || root.getChild(destination.root().getName()) != destination.root()) return null;
        return destination.path() + " " + input.substring(start);
    }

    private static boolean hasRedirect(CommandNode<CommandSourceStack> node) {
        if (node.getRedirect() != null) return true;
        try {
            for (var child : node.getChildren()) {
                if (hasRedirect(child)) return true;
            }
        } catch (UnsupportedOperationException ignored) {
            // Paper hides the children of vanilla commands from the API.
        }
        return false;
    }

    CommandNode<CommandSourceStack> node(String label, List<String> path) {
        Binding binding = find(label);
        if (binding == null) return null;
        CommandNode<CommandSourceStack> node = binding.command().tree();
        for (String part : path) {
            node = node.getChild(part);
            if (node == null) return null;
        }
        return node;
    }

    int dispatch(String label, String input, CommandSourceStack source)
            throws CommandSyntaxException {
        Binding binding = find(label);
        if (binding == null) throw ProxyTreeFactory.unknown();
        var proxy = new ProxyTreeFactory(this).create(label, binding.command().tree());
        String actual = input.split("\\s+", 2)[0];
        var root = LiteralArgumentBuilder.<CommandSourceStack>literal(actual)
                .requires(proxy.getRequirement()).executes(proxy.getCommand()).build();
        proxy.getChildren().forEach(root::addChild);
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        dispatcher.getRoot().addChild(root);
        return dispatcher.execute(input, source);
    }

    synchronized Object ownerByLabel(String input) {
        String label = input.toLowerCase(Locale.ROOT);
        int namespace = label.indexOf(':');
        if (namespace >= 0) label = label.substring(namespace + 1);
        List<Binding> holders = new ArrayList<>();
        leaving.values().forEach(holders::addAll);
        holders.addAll(candidates.values());
        for (Binding binding : holders) {
            CompiledCommand command = binding.command();
            if (command.label().equals(label) || command.aliases().contains(label)) return binding.owner();
        }
        return null;
    }

    /** Called only while Paper makes its registrar available. Never retains the registrar. */
    synchronized void onCommands(Commands commands) {
        active.clear();
        delivered.clear();
        registeredNodes = Map.of();
        var dispatcher = commands.getDispatcher();
        commandRoot = dispatcher == null ? null : dispatcher.getRoot();
        Map<CommandNode<CommandSourceStack>, Registration> nodes = new IdentityHashMap<>();
        ProxyTreeFactory proxies = new ProxyTreeFactory(this);
        Map<String, Binding> answering = new LinkedHashMap<>(candidates);
        // A module that starts as a replacement can replay this event, for example with Bukkit.reloadData().
        leaving.values().forEach(released -> released.forEach(entry -> answering.put(entry.command().label(), entry)));
        for (Binding binding : answering.values()) {
            CompiledCommand command = binding.command();
            active.put(command.label(), binding);
            var registered = commands.register(proxies.create(command.label(), command.tree()),
                    command.description(), command.aliases());
            if (commandRoot != null && binding.replies() != null) {
                for (String label : registered) {
                    var node = commandRoot.getChild(label);
                    indexLiterals(nodes, node, new Registration(command.label(), node, label));
                }
            }
            for (String label : labels(command)) {
                if (!registered.contains(label)) {
                    logger.warning(new Diagnostic(ErrorCode.COMMAND_LABEL_OCCUPIED_IN_PAPER,
                            "Command label /" + label + " from " + subject(binding.ownerName(), binding.instance())
                                    + " was not registered by Paper (label occupied).").render());
                }
            }
            reportReplacedVanillaCommands(binding, registered);
            delivered.put(command.label(), command.signature());
        }
        registeredNodes = nodes;
        if (!initialComplete) reportUnregisteredManualCommands();
        initialComplete = true;
    }
    private record Manual(Object owner, String subject, String label) { }
    record Binding(Object owner, String ownerName, Object instance, CompiledCommand command, FrameworkReplies replies) { }

}
