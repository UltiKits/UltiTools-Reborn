package com.ultikits.ultitools.commands.tabcomplete;

import java.util.Locale;
import org.bukkit.Bukkit;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.CmdSuggest;
import com.ultikits.ultitools.manager.CommandExecutionManager;
import com.ultikits.ultitools.utils.ReflectionUtil;

/**
 * Completer that invokes suggestion methods annotated with @CmdSuggest.
 *
 * @author wisdomme
 * @version 1.0.0
 * @since 6.2.0
 */
@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Invokes a @CmdParam(suggest=) method
public class MethodInvocationCompleter implements TabCompleter {
    
    private static final Logger logger = Logger.getLogger(MethodInvocationCompleter.class.getName());
    
    @Override
    public List<String> complete(TabCompletionContext context) {
        Method matchedMethod = context.getMatchedMethod();
        String parameterName = context.getParameterName();
        
        if (matchedMethod == null || parameterName == null) {
            return Collections.emptyList();
        }
        
        String suggestName = getSuggestName(matchedMethod, parameterName);
        if (suggestName == null || suggestName.isEmpty()) {
            return Collections.emptyList();
        }
        
        return new Compiled(context.getExecutorInstance(), suggestName).complete(context);
    }

    /** Owned by a compiled argument node. Sender, bean and translated hints remain request-local. */
    @org.jetbrains.annotations.ApiStatus.Internal
    public static final class Compiled implements TabCompleter {
        private final String suggestName;
        private final Method method;
        private final SuggestSignatureShape shape;

        public Compiled(Object executor, String suggestName) {
            this.suggestName = suggestName;
            Method[] found = getSuggestMethodsByName(executor, suggestName);
            method = found == null || found.length == 0 ? null : found[0];
            shape = method == null ? SuggestSignatureShape.UNSUPPORTED : classifySuggestSignature(method.getParameterTypes());
            if (method != null) method.trySetAccessible();
        }

        public Method method() { return method; }

        @Override public List<String> complete(TabCompletionContext context) {
            if (method != null) return invokeSuggestMethod(context, method, shape);
            // A missing provider leaves a module message path or literal hint.
            UltiToolsPlugin plugin = pluginForLabel(context.getCommandName());
            if (plugin != null) {
                String hint = plugin.moduleTexts().flatMap(texts -> texts.resolve(suggestName)).orElse(suggestName);
                if (!hint.isEmpty()) {
                    return Collections.singletonList(hint);
                }
            }
            return Collections.emptyList();
        }
    }

    /**
     * Gets the suggest method name for a parameter.
     */
    private String getSuggestName(Method method, String paramName) {
        Annotation[][] parameterAnnotations = method.getParameterAnnotations();
        for (Annotation[] annotations : parameterAnnotations) {
            for (Annotation annotation : annotations) {
                if (annotation instanceof CmdParam) {
                    CmdParam cmdParam = (CmdParam) annotation;
                    if (paramName.equals(cmdParam.value())) {
                        return cmdParam.suggest();
                    }
                }
            }
        }
        return null;
    }
    
    /**
     * Gets suggest methods by name from the executor class or @CmdSuggest classes.
     * <p>
     * {@code public static} (not {@code private}) so {@code PluginManager}'s load-time contract
     * validation (T-05-fix Part 2) can resolve exactly the method this completer would invoke at
     * completion time -- own class first, then {@code @CmdSuggest}-referenced classes -- without
     * a second, independently-maintained lookup implementation. Neither this method nor {@link
     * #findMethodsByName(Class, String)} reads instance state, so both are {@code static}.
     *
     * @param executor    the executor instance whose class (and {@code @CmdSuggest}-referenced
     *                    classes) is searched
     * @param suggestName the {@code @CmdParam.suggest()} value, a plain method name (with or
     *                    without a trailing {@code "()"})
     * @return the matching methods, or {@code null} if none found
     */
    public static Method[] getSuggestMethodsByName(Object executor, String suggestName) {
        if (executor == null) {
            return null;
        }
        
        // Remove () suffix if present
        String methodName = suggestName;
        if (methodName.endsWith("()")) {
            methodName = methodName.substring(0, methodName.length() - 2);
        }
        
        Class<?> executorClass = executor.getClass();
        
        // First check the executor class itself
        Method[] methods = findMethodsByName(executorClass, methodName);
        if (methods != null && methods.length > 0) {
            return methods;
        }
        
        // Then check @CmdSuggest annotated classes
        CmdSuggest cmdSuggest = executorClass.getAnnotation(CmdSuggest.class);
        if (cmdSuggest != null) {
            for (Class<?> suggestClass : cmdSuggest.value()) {
                methods = findMethodsByName(suggestClass, methodName);
                if (methods != null && methods.length > 0) {
                    return methods;
                }
            }
        }
        
        return null;
    }
    
    /**
     * Finds methods by name in a class.
     */
    private static Method[] findMethodsByName(Class<?> clazz, String methodName) {
        // Walk the hierarchy: on an AOP proxy, getDeclaredMethods() returns only the intercepted
        // overrides, so a suggest method declared elsewhere in the class would silently stop being
        // found. See issue #190.
        List<Method> found = new ArrayList<>();
        for (Method method : ReflectionUtil.getAllMethods(clazz)) {
            if (method.getName().equals(methodName)) {
                found.add(method);
            }
        }
        return found.isEmpty() ? null : found.toArray(new Method[0]);
    }
    
    /**
     * Invokes the suggest method and returns the results.
     */
    @SuppressWarnings("unchecked")
    private static List<String> invokeSuggestMethod(TabCompletionContext context, Method suggestMethod,
            SuggestSignatureShape shape) {
        try {
            if (requiresPlayer(shape) && context.getPlayer() == null) {
                return Collections.emptyList();
            }
            
            // Determine the target object
            Object target = context.getExecutorInstance();
            Class<?> declaringClass = suggestMethod.getDeclaringClass();
            
            if (!declaringClass.isInstance(target)) {
                // Need to get bean from container
                UltiToolsPlugin plugin = pluginForLabel(context.getCommandName());
                if (plugin != null) {
                    target = plugin.getContext().getBean(declaringClass);
                }
            }
            
            if (target == null) {
                return Collections.emptyList();
            }
            
            // Invoke with appropriate parameters, dispatched on the SAME classification
            // isInvocableSuggestSignature (and therefore PluginManager's load-time contract
            // check, T-05-fix Part 2) uses -- one decision point, not two independently
            // maintained lists of "which signatures are supported".
            Object result;
            switch (shape) {
                case NO_ARGS:
                    result = suggestMethod.invoke(target);
                    break;
                case PLAYER_ONLY:
                    result = suggestMethod.invoke(target, context.getPlayer());
                    break;
                case SENDER_ONLY:
                    result = suggestMethod.invoke(target, context.getSender());
                    break;
                case SENDER_AND_STRING:
                    result = suggestMethod.invoke(target, context.getSender(), context.getCurrentInput());
                    break;
                case SENDER_COMMAND_ARGS:
                    result = suggestMethod.invoke(target, context.getSender(), resolveCommand(context.getCommandName()),
                            context.getArgs());
                    break;
                case STRING_ONLY:
                    // Supply only the partial token.
                    result = suggestMethod.invoke(target, context.getCurrentInput());
                    break;
                case PLAYER_AND_STRING:
                    // Supply the player and the partial token in declaration order.
                    result = suggestMethod.invoke(target, context.getPlayer(), context.getCurrentInput());
                    break;
                case PLAYER_COMMAND_ARGS:
                    result = suggestMethod.invoke(target, context.getPlayer(), resolveCommand(context.getCommandName()),
                            context.getArgs());
                    break;
                case UNSUPPORTED:
                default:
                    // Unreachable by construction in a module that passed load --
                    // CommandContractValidator.validateCommandExecutorContract (T-05-fix Part 2) refuses to
                    // load any module whose @CmdParam.suggest() method-name resolves to a
                    // signature outside the supported shapes above. If this IS reached anyway (e.g. a
                    // signature that changed after load), fail loudly instead of silently
                    // invoking with the wrong arity and swallowing the result -- that silent
                    // wrong-invocation behaviour is exactly the defect class this fix exists to
                    // eliminate, not a fallback to preserve.
                    logger.log(Level.SEVERE, "Refusing to invoke suggest method with an unsupported "
                            + "signature (this should have been refused at load time): "
                            + declaringClass.getName() + "#" + suggestMethod.getName() + " has "
                            + suggestMethod.getParameterCount() + " parameter(s). Supported signatures: (), (Player), "
                            + "(String), (Player, String), (Player, Command, String[]), (CommandSender), "
                            + "(CommandSender, String), (CommandSender, Command, String[]).");
                    return Collections.emptyList();
            }
            
            return filterSuggestions(context, result);
        } catch (Exception e) {
            String failed = "Failed to invoke suggest method: " + suggestMethod.getName();
            if (CommandExecutionManager.isPanelCompletion()) {
                // The exception can quote what the panel user typed, for example a password.
                Throwable cause = e.getCause() == null ? e : e.getCause();
                logger.log(Level.WARNING, failed + " (" + cause.getClass().getName() + ")");
            } else {
                logger.log(Level.WARNING, failed, e);
            }
            return Collections.emptyList();
        }
    }

    private static List<String> filterSuggestions(TabCompletionContext context, Object result) {
        if (result == null) {
            return Collections.emptyList();
        }

        List<String> suggestions = new ArrayList<>();
        if (result instanceof Collection) {
            for (Object item : (Collection<?>) result) {
                suggestions.add(item.toString());
            }
        } else if (result instanceof String[]) {
            for (String item : (String[]) result) {
                suggestions.add(item);
            }
        }

        // Filter by current input
        String input = context.getCurrentInput().toLowerCase(Locale.ROOT);
        if (!input.isEmpty()) {
            // Keep values the author quoted; the command engine decides whether the parameter accepts quotes.
            String quoted = '"' + input.replace("\\", "\\\\").replace("\"", "\\\"");
            suggestions.removeIf(s -> {
                String value = s.toLowerCase(Locale.ROOT);
                return !value.startsWith(input) && !value.startsWith(quoted);
            });
        }

        return suggestions;
    }

    private static Command resolveCommand(String label) {
        var server = Bukkit.getServer();
        return server == null || label == null ? null : server.getCommandMap().getCommand(label);
    }

    /**
     * The signature shapes {@link #invokeSuggestMethod(TabCompletionContext, Method, SuggestSignatureShape)} knows how
     * to invoke a {@code @CmdParam.suggest()} method-name target with.
     */
    private enum SuggestSignatureShape {
        NO_ARGS,
        PLAYER_ONLY,
        STRING_ONLY,
        PLAYER_AND_STRING,
        PLAYER_COMMAND_ARGS,
        SENDER_ONLY,
        SENDER_AND_STRING,
        SENDER_COMMAND_ARGS,
        UNSUPPORTED
    }

    /**
     * Classifies {@code paramTypes} into the signature shape {@link
     * #invokeSuggestMethod(TabCompletionContext, Method, SuggestSignatureShape)} dispatches on. This is the SINGLE
     * decision point both invocation and load-time validation (via {@link
     * #isInvocableSuggestSignature(Class[])}) consult -- there is deliberately no second,
     * independently-maintained list of "which signatures are supported" for the two to drift out
     * of sync (T-05-fix Part 1 + Part 2).
     *
     * @param paramTypes the candidate suggest method's parameter types
     * @return the matching shape, or {@link SuggestSignatureShape#UNSUPPORTED} if none match
     */
    private static SuggestSignatureShape classifySuggestSignature(Class<?>[] paramTypes) {
        // Dispatch on arity FIRST (mirrors invokeSuggestMethod's own switch on the resulting
        // shape) rather than a flat chain of five independent length-and-type guards -- PMD's
        // NPathComplexity multiplies the path counts of sequential guard clauses even though
        // they are mutually exclusive by construction, which is what pushed the flat form to
        // 360 against a threshold of 200 for a method that is, in cyclomatic terms, just five
        // straight-line comparisons. Splitting by arity turns that multiplication into a sum.
        switch (paramTypes.length) {
            case 0:
                return SuggestSignatureShape.NO_ARGS;
            case 1:
                return classifySingleParamShape(paramTypes[0]);
            case 2:
                return classifyPlayerAndStringShape(paramTypes);
            case 3:
                return classifyPlayerCommandArgsShape(paramTypes);
            default:
                return SuggestSignatureShape.UNSUPPORTED;
        }
    }

    private static boolean requiresPlayer(SuggestSignatureShape shape) {
        return shape == SuggestSignatureShape.PLAYER_ONLY
                || shape == SuggestSignatureShape.PLAYER_AND_STRING
                || shape == SuggestSignatureShape.PLAYER_COMMAND_ARGS;
    }

    private static SuggestSignatureShape classifySingleParamShape(Class<?> paramType) {
        if (paramType == Player.class) {
            return SuggestSignatureShape.PLAYER_ONLY;
        }
        if (paramType == CommandSender.class) {
            return SuggestSignatureShape.SENDER_ONLY;
        }
        if (paramType == String.class) {
            return SuggestSignatureShape.STRING_ONLY;
        }
        return SuggestSignatureShape.UNSUPPORTED;
    }

    private static SuggestSignatureShape classifyPlayerAndStringShape(Class<?>[] paramTypes) {
        if (paramTypes[0] == Player.class && paramTypes[1] == String.class) {
            return SuggestSignatureShape.PLAYER_AND_STRING;
        }
        if (paramTypes[0] == CommandSender.class && paramTypes[1] == String.class) {
            return SuggestSignatureShape.SENDER_AND_STRING;
        }
        return SuggestSignatureShape.UNSUPPORTED;
    }

    private static SuggestSignatureShape classifyPlayerCommandArgsShape(Class<?>[] paramTypes) {
        if (paramTypes[0] == Player.class && paramTypes[1] == Command.class
                && paramTypes[2] == String[].class) {
            return SuggestSignatureShape.PLAYER_COMMAND_ARGS;
        }
        if (paramTypes[0] == CommandSender.class && paramTypes[1] == Command.class
                && paramTypes[2] == String[].class) {
            return SuggestSignatureShape.SENDER_COMMAND_ARGS;
        }
        return SuggestSignatureShape.UNSUPPORTED;
    }

    /**
     * Whether {@link #invokeSuggestMethod(TabCompletionContext, Method, SuggestSignatureShape)} can invoke a method with
     * exactly {@code paramTypes}. Exposed so {@code PluginManager}'s load-time contract check
     * (T-05-fix Part 2) can refuse a module whose {@code @CmdParam.suggest()} method-name value
     * resolves to a signature this completer cannot call -- naming the class, the mapping method
     * and the offending signature at load time, rather than invoking it with the wrong arity the
     * first time a player presses Tab.
     *
     * @param paramTypes the candidate suggest method's parameter types
     * @return {@code true} if this completer knows how to invoke a method with this exact
     *         parameter list
     */
    public static boolean isInvocableSuggestSignature(Class<?>[] paramTypes) {
        return classifySuggestSignature(paramTypes) != SuggestSignatureShape.UNSUPPORTED;
    }

    private static UltiToolsPlugin pluginForLabel(String label) {
        UltiTools instance = UltiTools.getInstance();
        return instance == null ? null : instance.getCommandManager().getPluginByLabel(label);
    }
}
