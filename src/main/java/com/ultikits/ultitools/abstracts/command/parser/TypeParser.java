package com.ultikits.ultitools.abstracts.command.parser;

import org.bukkit.command.CommandSender;

import javax.annotation.Nullable;
import java.util.Collection;
import java.util.List;

/**
 * Interface for parsing command argument strings into specific types.
 * Implementations should be thread-safe and stateless.
 * <p>
 * As of 7.10.0, a parser that is a component of a module or of a connected external plugin, for
 * example a class annotated with {@link com.ultikits.ultitools.annotations.Component}, is found
 * automatically. It can receive injected dependencies and serves only the annotation commands of
 * the module or plugin that owns it. Do not also register such a parser in
 * {@link TypeParserRegistry}, unless commands of other owners should use it too.
 * <p>
 * For a parameter type without a Brigadier or Paper mapping, the owner's parser components are
 * tried first, then {@link TypeParserRegistry}. A parser that lists the declared type itself, in either
 * place, comes before one that {@linkplain #supports supports} it through a supertype. An
 * enum type that neither serves is read by constant name, ignoring case. To accept only some
 * constants of an enum, supply a parser for it. The parser is chosen when the command is registered.
 * <p>
 * Parsing and suggestions run on the server thread, before cooldowns, usage limits and custom
 * validators, and possibly more than once for one input. Only look up values already in memory: do
 * not query a database, read a file or call a remote service, and do not change state.
 *
 * @param <T> the target type to parse into
 * @author wisdomme
 * @version 2.0.0
 * @since 6.2.0
 */
public interface TypeParser<T> {
    
    /**
     * Gets the primary type this parser handles.
     *
     * @return the primary type class
     */
    Class<T> getPrimaryType();
    
    /**
     * Gets all types this parser can handle, including array types.
     *
     * @return list of supported types
     */
    List<Class<?>> getSupportedTypes();
    
    /**
     * Parses a string value into the target type.
     * The framework's missing-permission diagnosis reads only the argument token when matching
     * a restricted branch and does not call this parser for that match.
     *
     * @param value the string value to parse
     * @return the parsed value, or null if parsing fails. As of 7.10.1, null refuses the command and the
     *         sender is told that the value is not valid
     * @throws TypeParseException if parsing fails with an error. Its message is shown to the sender;
     *                            use {@link TypeParseException#localized} for a translated reply
     */
    @Nullable
    T parse(String value) throws TypeParseException;

    /**
     * Returns the values offered by Tab completion for a parameter of this type. The framework keeps
     * those that start with the current input, ignoring case. Return plain values: they are quoted as
     * described in {@link com.ultikits.ultitools.annotations.command.CmdParam#suggest()}.
     * A parameter's own {@code @CmdParam(suggest = ...)} and an executor's {@code suggest} hook take
     * precedence. The default offers nothing.
     *
     * @param sender the sender requesting completion, which may be the console
     * @return the values to offer
     * @since 7.10.0
     */
    default Collection<String> suggestions(CommandSender sender) {
        return List.of();
    }
    
    /**
     * Parses multiple string values into an array of the target type.
     * Default implementation calls parse() for each value.
     *
     * @param values the string values to parse
     * @return the parsed array
     * @throws TypeParseException if parsing fails with an error
     */
    @SuppressWarnings("unchecked")
    default T[] parseArray(String[] values) throws TypeParseException {
        if (values == null || values.length == 0) {
            return (T[]) java.lang.reflect.Array.newInstance(getPrimaryType(), 0);
        }
        T[] result = (T[]) java.lang.reflect.Array.newInstance(getPrimaryType(), values.length);
        for (int i = 0; i < values.length; i++) {
            result[i] = parse(values[i]);
        }
        return result;
    }
    
    /**
     * Checks if this parser can handle the specified type.
     *
     * @param type the type to check
     * @return true if this parser can handle the type
     */
    default boolean supports(Class<?> type) {
        return getSupportedTypes().stream()
                .anyMatch(supported -> supported.isAssignableFrom(type) || supported.equals(type));
    }
    
    /**
     * Gets the priority of this parser. Higher priority parsers are checked first.
     * Default priority is 0. Give parsers of one owner for the same type different priorities.
     *
     * @return the parser priority
     */
    default int getPriority() {
        return 0;
    }
}
