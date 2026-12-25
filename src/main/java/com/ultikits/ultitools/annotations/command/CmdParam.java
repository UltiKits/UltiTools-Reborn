package com.ultikits.ultitools.annotations.command;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Binds a parameter to a named placeholder in {@link CmdMapping}.
 * <p>
 * For a single {@code String} argument, a leading double quote starts a quoted value:
 * {@code "a b"} supplies {@code a b} as one argument without the delimiters. Within the quotes,
 * {@code \"} and {@code \\} represent a double quote and a backslash, respectively. An unclosed
 * quoted value is a syntax error; a double quote inside an unquoted token is literal. A custom
 * {@code TypeParser} receives the parsed token and cannot recover the delimiters by default.
 * Use {@link #raw()} to preserve quotes and backslashes in a single token. A terminal
 * {@code <name...>} bound to {@code String} receives the remaining text, including any quotes.
 * A terminal {@code <name...>} bound to {@code String[]} splits that text on whitespace without
 * treating quotes as delimiters.
 * <p>
 * As of 7.10.0, a {@link java.time.Duration} parameter reads one token such as {@code 1d12h30m}. The units
 * are {@code w}, {@code d}, {@code h}, {@code m} (minutes) and {@code s}, in lower case, each used at most
 * once and largest first. The sender is told what is wrong, and the method does not run, when a number has
 * no unit, the token contains anything else, or the length is too long: the limit is half of
 * {@link Long#MAX_VALUE} milliseconds, so {@code System.currentTimeMillis() + time.toMillis()} cannot
 * overflow. {@code 0s} is accepted, and there is no word for "permanent"; declare a separate literal
 * mapping for it. A {@code TypeParser} for {@code Duration}, registered or a component of the
 * command's owner, replaces this syntax.
 *
 * @see <a href="https://dev.ultikits.com/guide/essentials/cmd-executor#basic-usage">Command Executor</a>
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.PARAMETER)
public @interface CmdParam {
    /**
     * @return parameter name
     */
    String value();

    /**
     * @return parameter suggestion
     * <br>
     * Resolution proceeds in up to four steps, in order (05-06 / D-07):
     * <ol>
     *     <li>A value starting with {@code @} (e.g. {@code "@players"}) resolves through a registered
     *     {@link com.ultikits.ultitools.commands.tabcomplete.TabCompleter} -- either one of the framework's
     *     four built-in keys ({@code @players}, {@code @worlds}, {@code @materials} (plus
     *     {@code @blocks}/{@code @items}), {@code @boolean} (plus {@code @toggle}) -- see
     *     {@link com.ultikits.ultitools.commands.tabcomplete.TabCompletionManager}) or a key a module
     *     registered at runtime. An <b>unknown</b> {@code @key} refuses the declaring module to load,
     *     naming the class, the method and the key -- it does NOT fall through to step 4.</li>
     *     <li>Any other value is treated as a method name. UltiTools-API will search for that method in
     *     the same class first.</li>
     *     <li>If the method is not found, it will search in the class which is indecated in
     *     {@link CmdSuggest}.</li>
     *     <li>If the method is still not found, it will return the string as the suggestion (i18n
     *     supported).</li>
     * </ol>
     * {@code @} is not a legal Java identifier start, so a plain method name can never collide with the
     * {@code @key} notation -- every pre-existing {@code suggest()} site needs zero change.
     * <p>
     * Method providers accept {@code ()}, {@code (String)}, or a {@code Player} or
     * {@code CommandSender} followed by either no arguments, {@code String} (the current input),
     * or {@code Command, String[]}. Player-typed providers run only for player requests;
     * CommandSender-typed and sender-independent providers also support non-player requests.
     * Registered completers should use {@code TabCompletionContext.getSender()} and check
     * {@code getPlayer()} for null before accessing player-specific state.
     * <p>
     * As of 7.10.0, return plain values. For a single {@code String}, an enum, a {@code World} read
     * {@linkplain #byName() by name}, or an argument parsed by a {@code TypeParser}, whether a component
     * or registered, the framework adds quotes and escapes to a value that contains whitespace or starts
     * with a double quote, so accepting {@code my shop} inserts {@code "my shop"} and the command
     * receives one argument. A value that is already one complete quoted string is offered as returned.
     * While the sender types inside an open quote, a provider receives the value without the quote as
     * the current input. If that request offers no match, the provider is called again with the input it
     * received before 7.10.0: split at whitespace, with the quote. After {@code "my sh}, the first current
     * input is {@code my sh} and the second is {@code sh}; the second time, only
     * {@code TabCompletionContext.getPartialArg()} holds the whole text {@code "my sh}. As of 7.10.1, an
     * earlier quoted argument is one entry of the arguments a provider receives, without its quotes; that
     * second request still splits it at whitespace. An earlier {@link #raw()} argument keeps its quotes.
     * Values for
     * {@link #raw()} arguments, {@code <name...>} placeholders and other argument types are never
     * quoted, and neither is a hint from step 4.
     *
     * With no value, the executor's {@code suggest} hook applies, then the parameter type's own
     * suggestions: those of its {@code TypeParser}, or, as of 7.10.0, the constants of an enum.
     *
     * @see CmdSuggest
     * @see com.ultikits.ultitools.commands.tabcomplete.TabCompletionManager
     */
    String suggest() default "";

    /**
     * Whether a single {@code String}, enum, {@code World} read {@linkplain #byName() by name} or custom
     * {@code TypeParser} argument should receive one whitespace-delimited token as typed, without
     * interpreting quotes or backslashes. Quotes cannot group spaces when this option is enabled.
     * Other argument types and greedy {@code <name...>} placeholders keep their existing parsing rules.
     * <p>
     * The client sees a raw parameter with no following command nodes as greedy solely to avoid
     * marking special characters red. The server still reads one token and reports extra text
     * according to the usual rules. When the node has a continuation, the client sees a word and
     * can still offer later completions after a word it can parse. Special characters may be marked
     * red in that case, but the vanilla client can still submit the command.
     * <p>
     * The server reader separates tokens at {@link Character#isWhitespace(char)}. A no-break space
     * ({@code U+00A0}) can therefore stay inside a player's raw token. Paper's console dispatch
     * ({@code normalizeSpace}) and the panel's remote-command normalizer ({@code canonicalCommandLine})
     * can turn it into a regular separator before parsing, splitting the same input into two tokens.
     *
     * @return whether to read this token verbatim
     * @since 7.4.0
     */
    boolean raw() default false;

    /**
     * Whether a single {@code World} argument is read as the name players know instead of Paper's
     * resource key. The argument then accepts the name of a loaded world, ignoring case, or its key
     * ({@code minecraft:the_nether}, or {@code the_nether} for the {@code minecraft} namespace). A name
     * wins over a key. Tab offers the names of loaded worlds, quoted when they contain whitespace,
     * unless {@link #suggest()} names another source. An unknown world is refused with one framework
     * message in the sender's language and the mapping does not run.
     * <p>
     * When more nodes follow the world, the client sees a quotable string and may mark a key red
     * because of its {@code ':'}. The vanilla client can still submit the command.
     * <p>
     * Only loaded worlds match; a command that acts on unloaded worlds still needs a {@code String}.
     * The command is refused when it is compiled if the parameter is not a single {@code World}.
     *
     * @return whether to read a world by its name
     * @since 7.10.0
     */
    boolean byName() default false;
}
