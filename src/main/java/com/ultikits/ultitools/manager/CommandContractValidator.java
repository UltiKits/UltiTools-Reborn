package com.ultikits.ultitools.manager;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.List;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.validation.CommandValidator;
import com.ultikits.ultitools.abstracts.command.validation.validators.CooldownValidator;
import com.ultikits.ultitools.abstracts.command.validation.validators.UsageLockValidator;
import com.ultikits.ultitools.annotations.command.CmdCD;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.UsageLimit;
import com.ultikits.ultitools.commands.tabcomplete.MethodInvocationCompleter;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionContext;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionManager;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import com.ultikits.ultitools.utils.ReflectionUtil;

final class CommandContractValidator {
    private CommandContractValidator() {
    }

    /**
     * The per-executor half of {@link PluginManager#validateCommandExecutorContracts(SimpleContainer)} --
     * package-private, not private, so {@code CommandContractValidatorTest} (same package)
     * can drive it directly with a hand-built fixture, without reflection or
     * {@code setAccessible(true)}. Mirrors the test-seam rationale already used for
     * {@link PluginManager#logPluginInitializationFailure(String, Throwable)}: this is not {@code public}, so
     * it never enters the published surface.
     * <p>
     * {@code @UsageLimit(LimitType.NONE)} is exempt -- it declares no limit to enforce, so
     * requiring {@code UsageLockValidator} for it would refuse a legitimate no-op declaration.
     *
     * @param executor the already-constructed executor instance
     * @throws PluginModuleException fail-closed (D-01, D-04), naming the offending class and,
     *                                when known, the offending mapping method
     */
    @SuppressWarnings("PMD.NPathComplexity") // Moved verbatim from PluginManager; splitting is out of scope for #1221 step 1.
    static void validateCommandExecutorContract(BaseCommandExecutor executor) {
        List<CommandValidator> validators = executor.getValidatorChain().getValidators();
        boolean hasCooldownValidator = false;
        boolean hasUsageLockValidator = false;
        for (CommandValidator validator : validators) {
            hasCooldownValidator |= validator instanceof CooldownValidator;
            hasUsageLockValidator |= validator instanceof UsageLockValidator;
        }

        Class<?> executorClass = executor.getClass();

        if (executorClass.isAnnotationPresent(CmdCD.class) && !hasCooldownValidator) {
            throw new PluginModuleException(ErrorCode.COMMAND_ANNOTATION_UNENFORCEABLE,
                    unenforceableCommandAnnotationMessage(executorClass, null, CmdCD.class, CooldownValidator.class));
        }
        UsageLimit classLevelUsageLimit = executorClass.getAnnotation(UsageLimit.class);
        if (classLevelUsageLimit != null && classLevelUsageLimit.value() != UsageLimit.LimitType.NONE
                && !hasUsageLockValidator) {
            throw new PluginModuleException(ErrorCode.COMMAND_ANNOTATION_UNENFORCEABLE,
                    unenforceableCommandAnnotationMessage(executorClass, null, UsageLimit.class, UsageLockValidator.class));
        }

        for (Method method : ReflectionUtil.getAllMethods(executorClass)) {
            if (!method.isAnnotationPresent(CmdMapping.class)) {
                continue;
            }
            if (method.isAnnotationPresent(CmdCD.class) && !hasCooldownValidator) {
                throw new PluginModuleException(ErrorCode.COMMAND_ANNOTATION_UNENFORCEABLE,
                        unenforceableCommandAnnotationMessage(executorClass, method, CmdCD.class, CooldownValidator.class));
            }
            UsageLimit methodUsageLimit = method.getAnnotation(UsageLimit.class);
            if (methodUsageLimit != null && methodUsageLimit.value() != UsageLimit.LimitType.NONE
                    && !hasUsageLockValidator) {
                throw new PluginModuleException(ErrorCode.COMMAND_ANNOTATION_UNENFORCEABLE,
                        unenforceableCommandAnnotationMessage(executorClass, method, UsageLimit.class, UsageLockValidator.class));
            }
            // D-07 / 05-06 Task 2: same walk, same method -- checked alongside the two rules
            // above rather than in a second pass over ReflectionUtil.getAllMethods, so the two
            // rules' ordering stays in one place.
            validateSuggestKeysForMethod(executorClass, method);
            // T-05-fix Part 2: same walk, same method -- a method-name suggest() value that
            // resolves to a signature MethodInvocationCompleter cannot invoke is refused here too.
            validateSuggestMethodSignatureForMethod(executor, executorClass, method);
        }
    }

    /**
     * Builds the refusal message for {@link #validateCommandExecutorContract(BaseCommandExecutor)},
     * naming the offending class and, when {@code method} is non-null, the offending mapping
     * method -- mirroring {@link PluginManager#additionalEntityRefusalMessage(String, Class, String)}'s
     * message-builder shape.
     *
     * @param executorClass          the offending executor class
     * @param method                 the offending mapping method, or {@code null} for a
     *                                class-level declaration
     * @param annotationType         the declared annotation ({@code @CmdCD} or
     *                                {@code @UsageLimit})
     * @param requiredValidatorType  the validator type the chain is missing
     * @return the refusal message
     */
    private static String unenforceableCommandAnnotationMessage(Class<?> executorClass, Method method,
            Class<? extends Annotation> annotationType, Class<? extends CommandValidator> requiredValidatorType) {
        String location = method != null ? "on method '" + method.getName() + "'" : "at the class level";
        return "Command executor '" + executorClass.getName() + "' declares @" + annotationType.getSimpleName()
                + " " + location + ", but its validator chain contains no "
                + requiredValidatorType.getSimpleName() + " -- the annotation would be silently unenforced. "
                + "Add " + requiredValidatorType.getSimpleName()
                + " to createDefaultValidatorChain() or the ValidatorChain passed to the constructor.";
    }

    /**
     * Validate constructor arguments for security.
    /**
     * D-07's load-time half of {@code @CmdParam.suggest} (05-06 Task 2) -- for {@code method}'s
     * {@code @CmdParam} parameters, a {@code suggest()} value beginning with {@code @} must name a
     * key already registered in {@link TabCompletionManager} at the moment this check runs, i.e.
     * after the container refresh (and therefore after completers registered in {@code @PostConstruct}). Called from inside {@link
     * #validateCommandExecutorContract(BaseCommandExecutor)}'s existing {@code @CmdMapping} method
     * walk -- not a second pass -- so the two checks' ordering stays in one place (D-01, D-04, D-07).
     * <p>
     * A {@code suggest()} value that does NOT start with {@code @} is out of scope here entirely --
     * including one naming a method that does not exist -- because that case keeps the published
     * i18n hint-text fallback ({@code CmdParam.java}'s javadoc), which D-07 leaves deliberately
     * unchanged. An unknown {@code @key} is an error in the command declaration; there is no opt-out (D-04).
     *
     * @param executorClass the executor class {@code method} belongs to, for the refusal message
     * @param method        the {@code @CmdMapping} method whose parameters are checked
     * @throws PluginModuleException fail-closed (D-07), naming the class, the method and the key
     */
    private static void validateSuggestKeysForMethod(Class<?> executorClass, Method method) {
        for (Parameter parameter : method.getParameters()) {
            CmdParam cmdParam = parameter.getAnnotation(CmdParam.class);
            if (cmdParam == null) {
                continue;
            }
            String suggest = cmdParam.suggest();
            if (suggest.isEmpty() || suggest.charAt(0) != '@') {
                continue;
            }
            if (TabCompletionManager.getInstance().getCompleter(suggest) == null) {
                throw new PluginModuleException(ErrorCode.COMMAND_SUGGEST_KEY_UNKNOWN,
                        unknownSuggestKeyMessage(executorClass, method, suggest));
            }
        }
    }

    /**
     * Builds the refusal message for {@link #validateSuggestKeysForMethod(Class, Method)}, naming
     * the offending class, method and key -- mirroring {@link
     * #unenforceableCommandAnnotationMessage(Class, Method, Class, Class)}'s message-builder shape.
     *
     * @param executorClass the offending executor class
     * @param method        the offending mapping method
     * @param key           the unknown {@code @key}
     * @return the refusal message
     */
    private static String unknownSuggestKeyMessage(Class<?> executorClass, Method method, String key) {
        return "Command executor '" + executorClass.getName() + "' declares @CmdParam(suggest = \""
                + key + "\") on method '" + method.getName() + "', but no completer is registered "
                + "under that key. Register a completer for '" + key + "' via "
                + "TabCompletionManager.getInstance().register(...) before this module loads, or fix "
                + "the typo -- an unknown @key does not fall back to the i18n hint text (D-07).";
    }

    /**
     * T-05-fix Part 2's load-time half of method-name {@code @CmdParam.suggest()} resolution: a
     * {@code suggest()} value that does NOT start with {@code @} names a method looked up EXACTLY
     * as {@link MethodInvocationCompleter#complete(TabCompletionContext)} looks it up at
     * completion time -- {@link MethodInvocationCompleter#getSuggestMethodsByName(Object, String)}
     * checks the executor's own class first, then any {@code @CmdSuggest}-referenced classes.
     * <p>
     * A real-machine UAT run on Paper 1.21.11 caught {@code MethodInvocationCompleter
     * .invokeSuggestMethod} falling into a final {@code else} branch that invoked ANY
     * unrecognized signature with ZERO arguments -- silently wrong, not a failure, so it surfaced
     * only as {@code IllegalArgumentException} the first time a player pressed Tab. 16 of 24 real
     * downstream {@code @CmdParam(suggest=)} call sites (every UltiWorlds suggest method, shaped
     * {@code (Player, String)}) were broken this way. This check closes the gap at its source:
     * if the resolved suggest method's signature is not one of the five shapes {@link
     * MethodInvocationCompleter#isInvocableSuggestSignature(Class[])} accepts, the module is
     * refused at load -- naming the class, the mapping method and the offending signature --
     * instead of loading cleanly and failing only on first invocation.
     * <p>
     * A {@code suggest()} value that resolves to NO method at all is out of scope here, exactly
     * as it is for {@link #validateSuggestKeysForMethod(Class, Method)} -- that keeps the
     * published i18n hint-text fallback, deliberately unchanged (D-07). {@link
     * MethodInvocationCompleter#complete(TabCompletionContext)} only ever invokes the FIRST
     * method {@code getSuggestMethodsByName} returns when a name resolves to more than one
     * overload, so only that first method's signature is validated here -- validating every
     * overload would refuse a module for an overload that is never actually called.
     *
     * @param executor      the already-constructed executor instance, needed for the SAME class
     *                       hierarchy / {@code @CmdSuggest} lookup {@link
     *                       MethodInvocationCompleter} performs at completion time
     * @param executorClass the executor class {@code method} belongs to, for the refusal message
     * @param method        the {@code @CmdMapping} method whose parameters are checked
     * @throws PluginModuleException fail-closed, naming the class, the method and the offending
     *                                signature
     */
    private static void validateSuggestMethodSignatureForMethod(BaseCommandExecutor executor,
            Class<?> executorClass, Method method) {
        for (Parameter parameter : method.getParameters()) {
            CmdParam cmdParam = parameter.getAnnotation(CmdParam.class);
            if (cmdParam == null) {
                continue;
            }
            String suggest = cmdParam.suggest();
            if (suggest.isEmpty() || suggest.charAt(0) == '@') {
                continue;
            }
            Method[] suggestMethods = MethodInvocationCompleter.getSuggestMethodsByName(executor, suggest);
            if (suggestMethods == null || suggestMethods.length == 0) {
                continue; // unknown method name -- D-07 keeps the i18n hint fallback, out of scope here
            }
            Method suggestMethod = suggestMethods[0];
            if (!MethodInvocationCompleter.isInvocableSuggestSignature(suggestMethod.getParameterTypes())) {
                throw new PluginModuleException(ErrorCode.COMMAND_SUGGEST_METHOD_UNINVOCABLE,
                        uninvocableSuggestMethodMessage(executorClass, method, suggestMethod));
            }
        }
    }

    /**
     * Builds the refusal message for {@link #validateSuggestMethodSignatureForMethod(
     * BaseCommandExecutor, Class, Method)}, naming the offending class, the mapping method and
     * the offending suggest method's declaring class, name and parameter signature -- mirroring
     * {@link #unknownSuggestKeyMessage(Class, Method, String)}'s message-builder shape.
     *
     * @param executorClass  the offending executor class
     * @param mappingMethod  the offending {@code @CmdMapping} method
     * @param suggestMethod  the resolved suggest method with the uninvocable signature
     * @return the refusal message
     */
    private static String uninvocableSuggestMethodMessage(Class<?> executorClass, Method mappingMethod,
            Method suggestMethod) {
        return "Command executor '" + executorClass.getName() + "' declares @CmdParam(suggest = \""
                + suggestMethod.getName() + "\") on method '" + mappingMethod.getName() + "', but '"
                + suggestMethod.getDeclaringClass().getName() + "#" + suggestMethod.getName()
                + formatParameterTypes(suggestMethod.getParameterTypes()) + "' has a signature the "
                + "tab-completion invoker cannot call. Supported signatures: (), (Player), (String), "
                + "(Player, String), (Player, Command, String[]), (CommandSender), "
                + "(CommandSender, String), (CommandSender, Command, String[]).";
    }

    /**
     * Formats {@code paramTypes} as a Java-source-like parameter list, e.g. {@code "(int)"} or
     * {@code "(Player, String)"}, for {@link #uninvocableSuggestMethodMessage(Class, Method,
     * Method)}.
     *
     * @param paramTypes the parameter types to format
     * @return the formatted parameter list, including the enclosing parentheses
     */
    private static String formatParameterTypes(Class<?>[] paramTypes) {
        StringBuilder builder = new StringBuilder("(");
        for (int i = 0; i < paramTypes.length; i++) {
            if (i > 0) {
                builder.append(", ");
            }
            builder.append(paramTypes[i].getSimpleName());
        }
        return builder.append(")").toString();
    }
}
