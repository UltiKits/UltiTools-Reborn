package com.ultikits.ultitools.command.engine;

import com.google.common.base.Equivalence;
import com.ultikits.ultitools.command.BrigadierCommand;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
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
    private final Map<String, String> delivered = new LinkedHashMap<>();
    private volatile Map<CommandNode<CommandSourceStack>, Registration> registeredNodes = Map.of();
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
        for (String label : labels(command)) {
            for (Binding previous : candidates.values()) {
                if (!sameOwner(owner, previous.owner()) && labels(previous.command()).contains(label)) {
                    logger.severe(new Diagnostic(ErrorCode.COMMAND_LABEL_ALREADY_OWNED,
                            "Command /" + label + " from " + subject(ownerName, instance)
                                    + " conflicts with " + subject(previous.ownerName(), previous.instance())
                                    + "; rejected.").render());
                    return false;
                }
            }
        }
        // A container rescan can revisit a live bean while adding another command.
        // Keep its parser and callbacks together until the owner actually unregisters it.
        Binding current = active.get(command.label());
        if (instance instanceof BrigadierCommand && current != null
                && current.owner() == owner && current.instance() == instance
                && HandWrittenCommands.hasCustomParser(current.command().tree())
                && HandWrittenCommands.hasCustomParser(command.tree())) {
            return true;
        }
        Binding binding = new Binding(owner, ownerName, instance, command, replies);
        candidates.put(command.label(), binding);
        if (command.signature().equals(delivered.get(command.label()))) {
            active.put(command.label(), binding);
            updatePlayers.run();
        } else {
            active.remove(command.label());
            if (initialComplete) warnDeferred(binding);
        }
        return true;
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
        List<String> labels = candidates.entrySet().stream()
                .filter(entry -> sameOwner(owner, entry.getValue().owner())).map(Map.Entry::getKey).toList();
        labels.forEach(candidates::remove);
        labels.forEach(active::remove);
        if (!labels.isEmpty()) updatePlayers.run();
    }

    synchronized void clear() {
        commandRoot = null;
        registeredNodes = Map.of();
        candidates.clear();
        active.clear();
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
        for (Binding binding : candidates.values()) {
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
        for (Binding binding : new ArrayList<>(candidates.values())) {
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
            List<String> labels = new ArrayList<>(command.aliases());
            labels.add(command.label());
            for (String label : labels) {
                if (!registered.contains(label)) {
                    logger.warning(new Diagnostic(ErrorCode.COMMAND_LABEL_OCCUPIED_IN_PAPER,
                            "Command label /" + label + " from " + subject(binding.ownerName(), binding.instance())
                                    + " was not registered by Paper (label occupied).").render());
                }
            }
            delivered.put(command.label(), command.signature());
        }
        registeredNodes = nodes;
        initialComplete = true;
    }
    record Binding(Object owner, String ownerName, Object instance, CompiledCommand command, FrameworkReplies replies) { }

}
