package com.ultikits.ultitools.abstracts.command;

import java.lang.reflect.Array;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;

import javax.annotation.Nullable;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Immutable command execution context containing all information about a command invocation.
 * This class follows the Context Object pattern, encapsulating command execution data.
 *
 * @author wisdomme
 * @version 2.0.0
 * @since 6.2.0
 */
@Getter
@Builder(toBuilder = true)
public final class CommandContext {

    /**
     * The sender of the command.
     */
    private final CommandSender sender;

    /**
     * The primary command label, without a namespace or slash.
     */
    private final String commandName;

    /**
     * The alias used to invoke the command.
     */
    private final String alias;

    /**
     * The typed text split at whitespace, so a quoted argument with a space takes several entries and
     * keeps its quotes. Use {@link #getParam(String)} for parsed values.
     */
    private final String[] rawArgs;

    /**
     * The parsed parameters mapped by their names.
     */
    @Builder.Default
    private final Map<String, Object> parsedParams = Collections.emptyMap();

    /**
     * The matched method for execution.
     */
    @Nullable
    private final Method matchedMethod;

    /**
     * The format string of the matched command.
     */
    @Nullable
    private final String matchedFormat;

    /**
     * The concrete {@link com.ultikits.ultitools.abstracts.command.BaseCommandExecutor} class
     * dispatching this command -- the live executor class captured by typed invocation, i.e.
     * the SAME class {@code PluginManager}'s load-time contract gate inspects via
     * {@code executor.getClass()}. The {@link #matchedMethod} method's {@code
     * getDeclaringClass()} is NOT always this class -- an inherited, unoverridden {@code
     * @CmdMapping} method's declaring class is whatever ancestor first declared it. Threading
     * the concrete executor class through the context lets {@code
     * com.ultikits.ultitools.utils.ReflectionUtil#resolveMethodOrClassAnnotation(Method, Class,
     * Class)} resolve a class-level {@code @CmdCD}/{@code @UsageLimit} against the class the
     * load-time gate actually checked, not an implementation detail of which ancestor happens to
     * declare the mapping method.
     * <p>
     * {@code null} for a context built without it (e.g. a unit test constructing {@link
     * CommandContext} directly) -- callers fall back to the pre-WR-02, declaring-class-only
     * resolution in that case; see {@code resolveMethodOrClassAnnotation}'s own javadoc.
     *
     * @since 6.3.0
     */
    @Nullable
    private final Class<?> executorClass;

    /**
     * The live executor instance captured by the typed command invocation.
     * The config-bound {@code @CmdCD} cache is kept per
     * executor instance, because neither the binding key nor the executor class identifies the
     * owning module when a {@code CooldownValidator} is shared (#531). {@code null} for a context
     * built without it.
     *
     * @since 6.3.0
     */
    @Nullable
    private final Object executor;

    /**
     * Timestamp when the command was received.
     */
    @Builder.Default
    private final long timestamp = System.currentTimeMillis();

    /**
     * Identity of this command call: unique to each context built from {@code builder()} and shared
     * by every context derived from it. A plain object, so holding it retains no sender or module.
     */
    @Getter(AccessLevel.NONE)
    @Builder.Default
    private final Object callIdentity = new Object();

    /**
     * Identifies the command call this context describes, by object identity. {@code toBuilder()},
     * {@link #withParsedParams(Map)} and {@link #withMatchedMethod(Method, String)} keep it, so a
     * validator recognizes the call it admitted after arguments were resolved. Start every new
     * call from {@code builder()}: calls derived from one shared template context share its
     * identity and cannot be told apart.
     *
     * @return the identity shared by all contexts of one call
     * @since 7.9.0
     */
    @ApiStatus.Internal
    public Object callIdentity() {
        return callIdentity;
    }

    /** Returns this context as part of the call with the given identity, if any, whatever it was built from. */
    CommandContext inCall(@Nullable Object identity) {
        return identity == null || callIdentity.equals(identity) ? this : toBuilder().callIdentity(identity).build();
    }

    /**
     * Checks if the sender is a player.
     *
     * @return true if sender is a player, false otherwise
     */
    public boolean isPlayer() {
        return sender instanceof Player;
    }

    /**
     * Gets the sender as a player.
     *
     * @return the player, or null if sender is not a player
     */
    @Nullable
    public Player getPlayer() {
        return isPlayer() ? (Player) sender : null;
    }

    /**
     * Gets the number of raw arguments, which are the typed text split at whitespace without regard to quotes.
     *
     * @return the number of raw arguments
     */
    public int getArgCount() {
        return rawArgs != null ? rawArgs.length : 0;
    }

    /**
     * Gets a raw argument at the specified index. Raw arguments are the typed text split at whitespace
     * without regard to quotes; use {@link #getParam(String)} for a parsed value.
     *
     * @param index the argument index (0-based)
     * @return the argument value, or null if index is out of bounds
     */
    @Nullable
    public String getArg(int index) {
        if (rawArgs == null || index < 0 || index >= rawArgs.length) {
            return null;
        }
        return rawArgs[index];
    }

    /**
     * Gets a parsed parameter by name.
     *
     * @param name the parameter name
     * @return the parameter values, or null if not found
     */
    @Nullable
    public Object getParam(String name) {
        return parsedParams.get(name);
    }

    /**
     * Gets a single parsed parameter value by name.
     *
     * @param name the parameter name
     * @return the first parameter value, or null if not found
     */
    @Nullable
    public Object getParamValue(String name) {
        Object value = parsedParams.get(name);
        if (value != null && value.getClass().isArray()) {
            return Array.getLength(value) == 0 ? null : Array.get(value, 0);
        }
        return value;
    }

    /**
     * Creates a new context with additional parsed parameters.
     *
     * @param params the parameters to add
     * @return a new context with the merged parameters
     */
    public CommandContext withParsedParams(Map<String, Object> params) {
        Map<String, Object> merged = new HashMap<>(this.parsedParams);
        merged.putAll(params);
        return this.toBuilder()
                .parsedParams(Collections.unmodifiableMap(merged))
                .build();
    }

    /**
     * Creates a new context with a matched method.
     *
     * @param method the matched method
     * @param format the command format
     * @return a new context with the matched method
     */
    public CommandContext withMatchedMethod(Method method, String format) {
        return this.toBuilder()
                .matchedMethod(method)
                .matchedFormat(format)
                .build();
    }

    /** Builds a {@link CommandContext}; Lombok supplies the members not written here. */
    public static class CommandContextBuilder {
        // Written by hand to keep it private: only toBuilder() and inCall may carry an identity over.
        private CommandContextBuilder callIdentity(Object identity) {
            this.callIdentity$value = identity;
            this.callIdentity$set = true;
            return this;
        }
    }
}
