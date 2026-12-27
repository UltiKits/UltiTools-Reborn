package com.ultikits.ultitools.command.engine;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.validation.validators.PermissionValidator;
import com.ultikits.ultitools.annotations.command.CmdConfirm;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.context.MergedAnnotationResolver;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.utils.ReflectionUtil;
import com.ultikits.ultitools.annotations.command.CmdTarget;

import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.World;
import org.jetbrains.annotations.Nullable;

/** Compiles the annotation model once, never matching strings during normal dispatch. */
final class CommandTreeCompiler {
    private final NativeArgumentTypes nativeTypes;
    private final CommandParsers parsers;

    CommandTreeCompiler(NativeArgumentTypes nativeTypes) { this(nativeTypes, CommandParsers.SHARED); }

    CommandTreeCompiler(NativeArgumentTypes nativeTypes, CommandParsers parsers) {
        this.nativeTypes = nativeTypes;
        this.parsers = parsers;
    }

    // Paper needs confirmation metadata on the final proxy, independently of sender eligibility.
    record Requirement(boolean restricted, Predicate<CommandSourceStack> access)
            implements Predicate<CommandSourceStack> {
        @Override public boolean test(CommandSourceStack source) { return access.test(source); }
    }

    @FunctionalInterface interface Invocation {
        int run(CommandContext<CommandSourceStack> context, Method method, Map<String, Object> values)
                throws CommandSyntaxException;
    }

    CompiledCommand compile(BaseCommandExecutor executor, String description, Invocation invocation,
            Command<CommandSourceStack> help) {
        CmdExecutor annotation = MergedAnnotationResolver.find(executor.getClass(), CmdExecutor.class);
        if (annotation == null || annotation.alias().length == 0) {
            throw missingLabels(executor, annotation);
        }
        return compile(executor, description, Arrays.asList(annotation.alias()), annotation.permission(),
                annotation.requireOp(), invocation, help);
    }

    static CommandCompilationException missingLabels(BaseCommandExecutor executor, @Nullable CmdExecutor annotation) {
        String executorName = executor.getClass().getName();
        return annotation == null
                ? new CommandCompilationException(ErrorCode.COMMAND_EXECUTOR_ANNOTATION_MISSING,
                        executorName + " is missing @CmdExecutor and no command labels were supplied")
                : new CommandCompilationException(ErrorCode.COMMAND_LABELS_MISSING,
                        executorName + " declares no @CmdExecutor labels");
    }

    CompiledCommand compile(BaseCommandExecutor executor, String description, List<String> aliases,
            String permission, boolean requireOp, Invocation invocation, Command<CommandSourceStack> help) {
        return compile(executor, description, aliases, permission, requireOp, invocation, help, warning -> {});
    }

    CompiledCommand compile(BaseCommandExecutor executor, String description, List<String> aliases,
            String permission, boolean requireOp, Invocation invocation, Command<CommandSourceStack> help,
            Consumer<String> warn) {
        rejectDuplicateFormats(executor);
        if (aliases.isEmpty()) {
            throw new CommandCompilationException(ErrorCode.COMMAND_LABELS_MISSING,
                    executor.getClass().getName() + " was not supplied any command labels");
        }
        List<String> labels = aliases.stream().map(s -> s.toLowerCase(Locale.ROOT)).toList();
        var classTarget = CommandAccess.classTarget(executor.getClass());
        Spec root = new Spec(labels.getFirst(), null, null);
        List<Method> methods = new ArrayList<>(executor.getMappings().values());
        methods.sort(Comparator.comparing(Method::toGenericString));
        for (Method method : methods) {
            CmdMapping mapping = method.getAnnotation(CmdMapping.class);
            if (mapping == null) continue;
            add(root, executor.getClass(), CommandAccess.compile(classTarget, method, mapping), mapping.format(), warn);
            warnMalformedDescription(method, mapping, warn);
        }
        boolean confirmRoot = requireOp || executor.getValidatorChain().getValidators().stream()
                .anyMatch(PermissionValidator::declaresOperatorRequirement);
        StringBuilder signature = new StringBuilder(labels.toString());
        signature.append('|').append(permission).append(':').append(requireOp).append(':').append(confirmRoot)
                .append(':').append(classTarget);
        appendSignature(root, signature);
        String helpLiteral = executor.helpCommand().toLowerCase(Locale.ROOT);
        signature.append("|help:").append(helpLiteral);
        LiteralCommandNode<CommandSourceStack> tree = (LiteralCommandNode<CommandSourceStack>)
                build(root, invocation, new SuggestionBridge(executor), executor.getClass(), List.of(), confirmRoot);
        boolean restricted = confirmRoot || requiresOp(tree.getCommand());
        var rootBuilder = tree.createBuilder().requires(new Requirement(restricted, source ->
                CommandAccess.root(permission, requireOp, source) && CommandAccess.target(classTarget, source.getSender())));
        if (tree.getCommand() == null) rootBuilder.executes(help);
        var guardedRoot = rootBuilder.build();
        tree.getChildren().forEach(guardedRoot::addChild);
        tree = guardedRoot;
        if (tree.getChild(helpLiteral) == null) tree.addChild(
                LiteralArgumentBuilder.<CommandSourceStack>literal(helpLiteral).executes(help)
                        .requires(new Requirement(confirmRoot, source -> CommandAccess.target(classTarget, source.getSender()))).build());
        return new CompiledCommand(labels.getFirst(), labels.subList(1, labels.size()), description, tree, signature.toString());
    }

    private static void warnMalformedDescription(Method method, CmdMapping mapping, Consumer<String> warn) {
        if (mapping.description().isEmpty() || GeneratedHelp.description(mapping) != null) return;
        warn.accept(method.getDeclaringClass().getName() + "#" + method.getName() + " [" + mapping.format()
                + "] has the @CmdMapping description '" + mapping.description() + "', which is not a"
                + " <namespace>:<path> message key. Generated help lists the command without a description.");
    }

    private static void warnRepeatedName(Method method, String format, String name, boolean greedy,
            Set<String> used, Consumer<String> warn) {
        int suffix = 2;
        while (used.contains(name + suffix)) suffix++;
        String free = name + suffix;
        warn.accept(method.getDeclaringClass().getName() + "#" + method.getName() + " [" + format
                + "] uses the parameter name '" + name + "' more than once. The command still runs, but the method"
                + " receives only the last value. The earlier ones are lost, so the command can act on the wrong"
                + " target. Rename the repeated placeholder, for example <" + free
                + (greedy ? "...>" : ">") + ", and add a @CmdParam(\"" + free + "\") parameter for it.");
    }

    private static void rejectDuplicateFormats(BaseCommandExecutor executor) {
        Map<String, Method> effective = executor.getMappings();
        for (Method method : ReflectionUtil.getAllMethods(executor.getClass())) {
            CmdMapping annotation = method.getAnnotation(CmdMapping.class);
            if (annotation == null) continue;
            Method winner = effective.get(annotation.format());
            // Subclass shadowing stays unchanged; only two effective declarations in one class conflict.
            if (winner != null && !winner.equals(method) && winner.getDeclaringClass().equals(method.getDeclaringClass())) {
                throw invalid(ErrorCode.COMMAND_MAPPING_DUPLICATE_PATH, executor.getClass(), method,
                        annotation.format(), "duplicate path with " + winner.getName());
            }
        }
    }

    private static void rejectInvalidConfirmation(Class<?> owner, Method method, String format) {
        CmdConfirm confirm = method.getAnnotation(CmdConfirm.class);
        if (confirm == null) return;
        // The upper bound is the longest a dialog can stay open; see ShowOptions.Builder#timeout.
        if (confirm.seconds() < 1 || confirm.seconds() > Duration.ofHours(12).toSeconds()) {
            throw invalid(ErrorCode.COMMAND_REGISTRATION_FAILED, owner, method, format,
                    "@CmdConfirm seconds must be from 1 to 43200, not " + confirm.seconds());
        }
        try {
            if (!confirm.message().isEmpty()) MessageKey.parse(confirm.message());
        } catch (IllegalArgumentException malformed) {
            throw invalid(ErrorCode.COMMAND_REGISTRATION_FAILED, owner, method, format,
                    "@CmdConfirm message must be a <namespace>:<path> message key, not '" + confirm.message() + "'");
        }
    }

    private void add(Spec root, Class<?> owner, CommandAccess access, String format, Consumer<String> warn) {
        Method method = access.method();
        rejectInvalidConfirmation(owner, method, format);
        String[] parts = format.isBlank() ? new String[0] : format.trim().split("\\s+");
        Map<String, Parameter> parameters = parameters(method);
        Spec current = root;
        Spec beforeLast = root;
        Map<String, Integer> names = new HashMap<>();
        for (int i = 0; i < parts.length; i++) {
            beforeLast = current;
            current = addPart(current, owner, method, format, parts, i, parameters, names, warn);
        }
        for (String name : parameters.keySet()) {
            if (!names.containsKey(name)) {
                throw invalid(ErrorCode.COMMAND_PARAMETER_BINDING_MISMATCH, owner, method, format,
                        "@CmdParam " + name + " is absent from format");
            }
        }
        claim(current, owner, access, format);
        if (parts.length > 0 && optionalName(parts[parts.length - 1], parameters) != null) {
            // The omitted form is an ordinary mapping of the same method, one node earlier.
            claim(beforeLast, owner, access, format);
            beforeLast.optionalChild = access;
        }
    }

    private static void claim(Spec spec, Class<?> owner, CommandAccess access, String format) {
        if (spec.access != null) {
            throw invalid(ErrorCode.COMMAND_MAPPING_DUPLICATE_PATH, owner, access.method(), format,
                    "duplicate path with " + spec.access.method().getName());
        }
        spec.access = access;
        spec.format = format;
    }

    /** The parameter named by {@code [name]} or {@code [name...]}; null for a literal in brackets. */
    private static @Nullable String optionalName(String part, Map<String, Parameter> parameters) {
        if (!part.startsWith("[") || !part.endsWith("]")) return null;
        String name = part.substring(1, part.length() - (part.endsWith("...]") ? 4 : 1));
        return parameters.containsKey(name) ? name : null;
    }

    private static void checkOptional(String part, boolean last, Class<?> type, Class<?> owner, Method method, String format) {
        String reason = null;
        if (part.endsWith("...]")) {
            reason = "optional parameter " + part + " cannot be greedy; <name...> already accepts an empty tail";
        } else if (!last) {
            reason = "optional parameter must be last: " + part;
        } else if (type.isPrimitive()) {
            reason = "optional parameter " + part + " is null when omitted, so it cannot be " + type.getName()
                    + "; use the wrapper type";
        }
        if (reason != null) throw invalid(ErrorCode.COMMAND_PARAMETER_BINDING_MISMATCH, owner, method, format, reason);
    }

    private Spec addPart(Spec parent, Class<?> owner, Method method, String format, String[] parts, int index,
            Map<String, Parameter> parameters, Map<String, Integer> names, Consumer<String> warn) {
        String part = parts[index];
        String optional = optionalName(part, parameters);
        if (optional != null) {
            if (names.containsKey(optional)) {
                throw invalid(ErrorCode.COMMAND_PARAMETER_BINDING_MISMATCH, owner, method, format,
                        "'" + optional + "' is already used earlier in the format, so " + part + " cannot name it again");
            }
            checkOptional(part, index == parts.length - 1, parameters.get(optional).getType(), owner, method, format);
        } else if (!part.startsWith("<") || !part.endsWith(">")) {
            return child(parent, part.toLowerCase(Locale.ROOT), null, owner, method, format);
        }
        boolean greedy = part.endsWith("...>");
        if (greedy && index != parts.length - 1) {
            throw invalid(ErrorCode.COMMAND_GREEDY_POSITION_INVALID, owner, method, format,
                    "greedy parameter must be last: " + part);
        }
        String name = optional != null ? optional : part.substring(1, part.length() - (greedy ? 4 : 1));
        Parameter parameter = parameters.get(name);
        if (parameter == null) {
            throw invalid(ErrorCode.COMMAND_PARAMETER_BINDING_MISMATCH, owner, method, format,
                    "missing @CmdParam for " + name);
        }
        int occurrence = names.merge(name, 1, Integer::sum);
        if (occurrence == 2) warnRepeatedName(method, format, name, greedy, parameters.keySet(), warn);
        CmdParam binding = parameter.getAnnotation(CmdParam.class);
        boolean rawRequested = binding.raw();
        if (binding.byName() && (greedy || !parameter.getType().equals(World.class))) {
            throw invalid(ErrorCode.COMMAND_ARGUMENT_TYPE_UNMAPPED, owner, method, format,
                    "@CmdParam(byName = true) on " + part + " needs a single org.bukkit.World parameter, not "
                            + (greedy ? "greedy " : "") + parameter.getType().getTypeName());
        }
        ArgumentMapping argument;
        try {
            argument = binding.byName() ? ArgumentMapping.worldByName(rawRequested, nativeTypes)
                    : ArgumentMapping.of(parameter.getType(), greedy, rawRequested, nativeTypes, parsers);
        } catch (CommandCompilationException failure) {
            var diagnostic = failure.diagnostic();
            throw invalid(diagnostic == null ? ErrorCode.COMMAND_ARGUMENT_TYPE_UNMAPPED : diagnostic.code(),
                    owner, method, format, diagnostic == null ? failure.getMessage() : diagnostic.whatHappened());
        }
        if (occurrence == 1 && rawRequested && !argument.raw()) {
            String reason = greedy ? "it is greedy" : parameter.getType().getTypeName() + " does not use single-token text parsing";
            warn.accept(method.getDeclaringClass().getName() + "#" + method.getName() + " parameter " + part
                    + " ignores @CmdParam(raw = true) because " + reason + ". Remove raw = true, or use a non-greedy"
                    + " String, enum or custom TypeParser argument for verbatim input.");
        }
        return child(parent, name, argument, owner, method, format);
    }

    private Spec child(Spec parent, String name, ArgumentMapping argument, Class<?> owner, Method method, String format) {
        if (argument != null) {
            for (Spec sibling : parent.children.values()) {
                if (sibling.argument != null && (!sibling.name.equals(name)
                        || !sibling.argument.signature().equals(argument.signature()))) {
                    throw invalid(ErrorCode.COMMAND_MAPPING_NODE_CONFLICT, owner, method, format,
                            "competing parameter " + parameterDescription(name, argument, sibling.name.equals(name))
                                    + " with " + parameterDescription(sibling.name, sibling.argument, sibling.name.equals(name))
                                    + " in " + sibling.firstMethod.getName());
                }
            }
        }
        Spec existing = parent.children.get(name);
        if (existing != null) {
            if ((existing.argument == null) != (argument == null)) {
                throw invalid(ErrorCode.COMMAND_MAPPING_NODE_CONFLICT, owner, method, format,
                        "literal and parameter have the same node name '" + name + "' (also in "
                                + existing.firstMethod.getName() + ")");
            }
            return existing;
        }
        Spec result = new Spec(name, argument, method);
        parent.children.put(name, result);
        return result;
    }

    private static String parameterDescription(String name, ArgumentMapping argument, boolean includeType) {
        return "'" + name + "'" + (includeType ? " (" + argument.javaType().getTypeName()
                + (argument.greedy() ? ", greedy" : argument.raw() ? ", raw" : "")
                + (argument.worldByName() ? ", by name" : "") + ")" : "");
    }

    private static Map<String, Parameter> parameters(Method method) {
        Map<String, Parameter> result = new LinkedHashMap<>();
        for (Parameter parameter : method.getParameters()) {
            CmdParam annotation = parameter.getAnnotation(CmdParam.class);
            if (annotation != null) result.put(annotation.value(), parameter);
        }
        return result;
    }

    private CommandNode<CommandSourceStack> build(Spec spec, Invocation invocation,
            SuggestionBridge suggestions, Class<?> owner, List<Spec> ancestors, boolean rootRequiresOp) {
        List<Spec> path = new ArrayList<>(ancestors);
        if (spec.argument != null) path.add(spec);
        List<CommandAccess> uses = methods(spec);
        ArgumentBuilder<CommandSourceStack, ?> builder = spec.argument == null
                ? LiteralArgumentBuilder.<CommandSourceStack>literal(spec.name)
                : argumentBuilder(spec, spec.argument.typeForNode(spec.children.isEmpty()), suggestions, uses);
        if (spec.access != null) builder.executes(new MappingCommand(spec.access, path, null, invocation));
        for (Spec child : spec.children.values()) {
            if (spec.optionalChild != null && child.argument == null) {
                throw invalid(ErrorCode.COMMAND_MAPPING_NODE_CONFLICT, owner, spec.optionalChild.method(), spec.format,
                        "literal '" + child.name + "' in " + child.firstMethod.getName()
                                + " is at the position of the optional parameter; use a required parameter or move the literal");
            }
            if (child.argument != null) child.nodeName = nodeName(child, path, spec.children.keySet());
            builder.then(build(child, invocation, suggestions, owner, path, rootRequiresOp));
            if (child.argument != null && child.argument.greedy()) {
                if (spec.access != null) {
                    throw invalid(ErrorCode.COMMAND_MAPPING_DUPLICATE_PATH, owner, child.firstMethod,
                            child.format, "duplicate executable path for empty greedy arguments with " + spec.access.method().getName());
                }
                List<Spec> greedyPath = new ArrayList<>(path);
                greedyPath.add(child);
                builder.executes(new MappingCommand(child.access, greedyPath, child.nodeName, invocation));
            }
        }
        Predicate<CommandSourceStack> access = source -> {
            for (var use : uses) {
                if (use.suggestible(source)) return true;
            }
            return uses.isEmpty();
        };
        boolean restricted = rootRequiresOp || requiresOp(builder.getCommand())
                || uses.stream().allMatch(CommandAccess::requireOp);
        // Leave mixed prefixes to Paper unless the prefix itself executes an operator mapping.
        if (restricted || uses.stream().noneMatch(CommandAccess::requireOp)) {
            access = new Requirement(restricted, access);
        }
        return builder.requires(access).build();
    }

    /**
     * The client reads parsed arguments by node name, so a name may occur only once on a path.
     * Siblings count too, because Brigadier merges children that share a name.
     */
    private static String nodeName(Spec child, List<Spec> above, Set<String> siblings) {
        Set<String> taken = new HashSet<>(siblings);
        taken.remove(child.name);
        for (Spec spec : above) taken.add(spec.nodeName);
        String name = child.name;
        while (taken.contains(name)) name += "_";
        return name;
    }

    private static boolean requiresOp(Command<CommandSourceStack> command) {
        return command instanceof MappingCommand mapping && mapping.access().requireOp();
    }

    private static List<CommandAccess> methods(Spec spec) {
        List<CommandAccess> methods = new ArrayList<>();
        if (spec.access != null) methods.add(spec.access);
        spec.children.values().forEach(child -> methods.addAll(methods(child)));
        // A mapping with an optional parameter owns two nodes but supplies its suggestions once.
        return methods.stream().distinct().toList();
    }

    private static <T> RequiredArgumentBuilder<CommandSourceStack, T> argumentBuilder(Spec spec, ArgumentType<T> type,
            SuggestionBridge suggestions, List<CommandAccess> uses) {
        return RequiredArgumentBuilder.<CommandSourceStack, T>argument(spec.nodeName, type)
                .suggests(suggestions.provider(uses, spec.name, type, spec.argument));
    }

    private static int invoke(CommandContext<CommandSourceStack> context, Method method, List<Spec> path,
            String empty, Invocation invocation) throws CommandSyntaxException {
        // A repeated name binds one Java parameter: only its last value is converted.
        Map<String, Spec> bound = new LinkedHashMap<>();
        for (Spec spec : path) bound.put(spec.name, spec);
        Map<String, Object> values = new LinkedHashMap<>();
        for (Spec spec : bound.values()) {
            values.put(spec.name, spec.argument.value(context, spec.nodeName, spec.nodeName.equals(empty)));
        }
        return invocation.run(context, method, values);
    }

    private static void appendSignature(Spec spec, StringBuilder out) {
        out.append('(').append(spec.name).append(':').append(spec.argument == null ? "literal" : spec.argument.signature());
        if (spec.access != null) {
            CmdMapping mapping = spec.access.method().getAnnotation(CmdMapping.class);
            out.append("|exec:").append(mapping.permission()).append(':').append(mapping.requireOp())
                    .append(':').append(spec.access.method().isAnnotationPresent(CmdTarget.class)
                            ? spec.access.method().getAnnotation(CmdTarget.class).value() : "inherited");
        }
        spec.children.values().forEach(child -> appendSignature(child, out));
        out.append(')');
    }

    private static CommandCompilationException invalid(ErrorCode code, Class<?> owner, Method method,
            String format, String reason) {
        return new CommandCompilationException(code, owner.getName() + "#" + method.getName() + " [" + format + "]: " + reason);
    }

    record MappingCommand(CommandAccess access, List<Spec> path, String empty, Invocation invocation)
            implements Command<CommandSourceStack> {
        Method method() { return access.method(); }
        @Override public int run(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
            return invoke(context, access.method(), path, empty, invocation);
        }
    }

    private static final class Spec {
        final String name;
        final ArgumentMapping argument;
        final Method firstMethod;
        final Map<String, Spec> children = new LinkedHashMap<>();
        /** The declared name, or a free variant of it when that name is taken; see {@link #nodeName}. */
        String nodeName;
        CommandAccess access;
        String format;
        /** The mapping that also runs here because its last parameter is optional. */
        CommandAccess optionalChild;
        Spec(String name, ArgumentMapping argument, Method firstMethod) {
            this.name = name;
            this.nodeName = name;
            this.argument = argument;
            this.firstMethod = firstMethod;
        }
    }
}
