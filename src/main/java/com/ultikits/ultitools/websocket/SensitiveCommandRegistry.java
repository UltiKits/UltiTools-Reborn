package com.ultikits.ultitools.websocket;

import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The table of commands whose arguments must never reach UltiCloud or, as of 7.10.0, the server's own command log, and
 * the redaction rule that enforces it.
 * <p>
 * A command such as {@code /login <password>} carries a secret in its arguments. Anything the
 * framework sends to UltiCloud (the panel's console log stream, including the start-up lines
 * replayed once the stream opens; error reports; chat events) is passed through
 * {@link #redactText(String)} on its way out, which keeps a registered command's name and replaces
 * everything after it with {@code ***}. A player-command event never carries arguments at all,
 * registered or not: it carries {@link #commandName(String)} only.
 * <p>
 * <b>Data sent to UltiCloud is redacted, and so are the framework's own remote-command
 * records.</b> As of 6.4.0, when the panel's remote console runs a registered command, the
 * framework's own lines about it (the {@code [Remote command] > ...} echo and the refusal and
 * failure lines, which reach the server console, {@code latest.log} and the panel's log stream)
 * and its entry in the remote-action log ({@code plugins/UltiTools/security/action.log.*}) show
 * the command followed by {@code ***} instead of its arguments, for example
 * {@code [Remote command] > logadmin ***}. Before 6.4.0 those local records carried the full
 * command line. The command itself is always dispatched with its arguments.
 * <p>
 * <b>The server's own command log.</b> As of 7.10.0, the {@code <player> issued server command: ...} line that Paper
 * writes when a player sends a command, or clicks a sign that runs one, is redacted too. With {@code login}
 * registered, the console, {@code latest.log} and every other Log4j appender receive
 * {@code Steve issued server command: /login ***}. The line keeps its level, time and logger, and a command that is
 * not registered is logged as before, even when its arguments mention a registered one. The text sent to UltiCloud is
 * redacted as free text, so there such a mention is cut off too. This is on by default. The operator can turn it off with
 * {@code logging.redact-sensitive-commands: false} in {@code plugins/UltiTools/config.yml}; the text sent to UltiCloud
 * stays redacted. Only this line is covered. These still hold the original text:
 * <ul>
 *   <li>a line logged before the command was registered, or in the instant in which the server's Log4j configuration
 *       is being replaced;</li>
 *   <li>the server's error lines for a command that throws or that the server refuses, and every line another plugin
 *       logs;</li>
 *   <li>what other plugins see in command events or in a filter on the whole Log4j configuration;</li>
 *   <li>every line on a server whose whole Log4j context is asynchronous, which is not Paper's default. The framework
 *       then logs one warning.</li>
 * </ul>
 * A command is the wrong place for a secret if you can avoid it. Asking for it in a dialog
 * ({@link com.ultikits.ultitools.ui.TextInput}) sends no command, so no command line is logged. Paper logs what a
 * dialog submits only at level {@code DEBUG}, which is off by default.
 * <p>
 * <b>Matching.</b> A command line matches when its first word, with one leading {@code /} and a
 * {@code namespace:} prefix removed, equals a registered name, compared case-insensitively
 * ({@link Locale#ROOT}, so a Turkish or other default locale does not change the result). With
 * {@code login} registered, all of {@code /login}, {@code /LOGIN}, {@code example:login} and
 * {@code /example:Login} match. Names are stored in that normalised form, so registering
 * {@code example:login} registers {@code login}.
 * <p>
 * <b>Separators.</b> Players can type characters the server does not split a command at. As of 7.9.0 every
 * whitespace, control, format or otherwise blank character is treated as a separator (see {@code isBlank}): it may
 * stand before or after the slash, after the name, or inside it without hiding a registered command. A quote
 * character ends the name too. Any other character is part of the name, so with {@code login} registered
 * {@code /loginfo} and {@code /login-info} stay different commands.
 * <p>
 * <b>Nested commands.</b> The server's {@code execute} and {@code return} commands run what follows {@code run} as
 * another command. As of 7.9.0 redaction looks for a registered command there as well.
 * <p>
 * <b>The table starts empty</b> when constructed. The framework's own registry
 * ({@code UltiTools#getSensitiveCommandRegistry()}) is built by {@link #withFrameworkCommands()} and, as of 6.4.0,
 * holds the framework's one secret-carrying command, {@code ulticloud} ({@code /ulticloud login <code>} carries a
 * single-use re-pair code). Register each secret-carrying command and all its aliases in the module
 * hook {@code registerSelf()} or the external plugin hook {@code onEnable()}, before a player can use it:
 * <pre>{@code
 * UltiTools.getInstance().getSensitiveCommandRegistry()
 *         .register("login", "l", "register", "reg", "changepassword");
 * }</pre>
 * As of 7.10.0 a managed bean of a module or a connected external plugin can also inject the framework's registry by
 * this type and register from its {@code @PostConstruct} method.
 * <p>
 * Registration is safe from any thread, takes effect immediately whether or not the server is
 * linked to UltiCloud, and is idempotent, so registering again after a module reload is harmless.
 * There is deliberately no way to unregister: a name stays redacted until the server restarts,
 * so one caller cannot weaken another caller's redaction.
 * <p>
 * Unlike the rest of this package, this class is a stable, public extension point for modules and external plugins.
 *
 * @since 6.3.1
 */
public final class SensitiveCommandRegistry {

    /** What replaces a registered command's arguments. */
    private static final String REDACTED = " ***";

    /**
     * The framework's own secret-carrying commands: {@code ulticloud}, whose {@code login <code>} form carries the
     * single-use re-pair code of the panel's "Revoke and re-pair" action (issue #869). Its other subcommands carry
     * no arguments, so redacting the whole command loses nothing.
     */
    static final String[] FRAMEWORK_COMMANDS = {"ulticloud"};

    /**
     * The server's own commands that parse the text after a {@link #NESTED_COMMAND_KEYWORD} argument as a command of
     * its own. No other command of Paper 26.3 leads back to the root of the command tree.
     */
    private static final Set<String> NESTING_COMMANDS = Set.of("execute", "return");

    private static final int LONGEST_NESTING_COMMAND = "execute".length();

    private static final String NESTED_COMMAND_KEYWORD = "run";

    /** The registered names, normalised by {@link #normalize(String)}. */
    private final Set<String> names = ConcurrentHashMap.newKeySet();

    /** The length of the longest name ever registered; no longer text needs looking up. */
    private final AtomicInteger longestName = new AtomicInteger();

    /**
     * Creates an empty registry.
     */
    public SensitiveCommandRegistry() {
        // Starts empty by design; the framework's own registry comes from withFrameworkCommands().
    }

    /**
     * Creates the framework's registry: a new registry with {@link #FRAMEWORK_COMMANDS} registered, so a player who
     * types {@code /ulticloud login <code>} by mistake (the command is console-only and refuses, but the server
     * still logs the line) does not stream the code to UltiCloud.
     *
     * @return a new registry holding the framework's own commands
     * @since 6.4.0
     */
    public static SensitiveCommandRegistry withFrameworkCommands() {
        SensitiveCommandRegistry registry = new SensitiveCommandRegistry();
        registry.register(FRAMEWORK_COMMANDS);
        return registry;
    }

    /**
     * Registers command names whose arguments must reach neither UltiCloud nor the server's own command log.
     * <p>
     * Each name is normalised first ({@link #normalize(String)}), so {@code "/Login"},
     * {@code "login"} and {@code "example:login"} all register {@code login}. A {@code null}
     * array, and {@code null} or blank names, are ignored. Registering a name twice is harmless.
     *
     * @param commandNames the command names and aliases to register
     */
    public void register(String... commandNames) {
        if (commandNames == null) {
            return;
        }
        for (String name : commandNames) {
            String normalized = normalize(name);
            if (!normalized.isEmpty()) {
                longestName.accumulateAndGet(normalized.length(), Math::max);
                names.add(normalized);
            }
        }
    }

    /**
     * Whether a command line starts with a registered command.
     *
     * @param commandLine a command line as typed, with or without the leading {@code /}
     * @return {@code true} if the line's command is registered
     */
    public boolean isSensitive(String commandLine) {
        return commandLine != null && nameEnd(commandLine, nameStart(commandLine, 0, commandLine.length()),
                commandLine.length(), names, longestName.get()) >= 0;
    }

    /**
     * Normalises one command token: drops every whitespace and invisible character, strips one leading
     * {@code /} and a {@code namespace:} prefix, and lower-cases the rest with {@link Locale#ROOT}.
     * <p>
     * {@code "/login"} and {@code "/Example:LOGIN"} give {@code "login"}; {@code "//login"} gives
     * {@code "/login"} (only one slash is stripped, so a {@code //} command stays distinct);
     * {@code "login:"} gives an empty string.
     *
     * @param commandToken one command token, possibly {@code null}
     * @return the normalised name, or an empty string for a {@code null} or blank token
     */
    public static String normalize(String commandToken) {
        if (commandToken == null) {
            return "";
        }
        StringBuilder visible = new StringBuilder(commandToken.length());
        commandToken.codePoints().filter(c -> !isBlank(c)).forEach(visible::appendCodePoint);
        return bareName(visible.substring(visible.indexOf("/") == 0 ? 1 : 0));
    }

    /** Strips the {@code namespace:} prefix of a name without its slash, and lower-cases the rest. */
    private static String bareName(String name) {
        return name.substring(name.lastIndexOf(':') + 1).toLowerCase(Locale.ROOT);
    }

    /**
     * The normalised name of a command line's command: what follows its optional slash, up to the first
     * whitespace, invisible or quote character, in the form {@link #normalize(String)} gives it.
     * <p>
     * {@code "/example:Login pw"} gives {@code "login"}, {@code "  /spawn"} gives
     * {@code "spawn"}, {@code "/MSG Alex hi"} gives {@code "msg"}. This is the only part of a
     * player's command that the framework sends to UltiCloud in a command event.
     *
     * @param commandLine a command line as typed, possibly {@code null}
     * @return the normalised command name, or an empty string for a {@code null} or blank line
     */
    public static String commandName(String commandLine) {
        if (commandLine == null) {
            return "";
        }
        int start = nameStart(commandLine, 0, commandLine.length());
        int end = start;
        while (end < commandLine.length() && !isSeparator(commandLine.codePointAt(end))) {
            end += Character.charCount(commandLine.codePointAt(end));
        }
        return bareName(commandLine.substring(start, end));
    }

    /**
     * Redacts one command line: when its command is registered and arguments follow, keeps the
     * command as typed and replaces the arguments with {@code ***}. A registered command that the
     * line's command runs in turn is treated the same way.
     * <p>
     * With {@code login} registered, {@code "/login hunter2"} gives {@code "/login ***"}, while
     * {@code "/login"} and {@code "/login   "} (no arguments) are returned unchanged, as is any
     * line whose command is not registered.
     *
     * @param commandLine a command line as typed, possibly {@code null}
     * @return the redacted line, or the line itself when nothing needs redacting
     */
    public String redactCommandLine(String commandLine) {
        if (commandLine == null || names.isEmpty()) {
            return commandLine;
        }
        int cut = findRedactionPoint(commandLine, 0, commandLine.length(), true);
        return cut < 0 ? commandLine : commandLine.substring(0, cut) + REDACTED;
    }

    /**
     * Redacts free text, such as a log line, an exception message or a stack trace, before it is
     * sent to UltiCloud.
     * <p>
     * Each line ({@code \n}, {@code \r\n} or {@code \r} separated; the separators are kept) is
     * handled on its own. A command starts at a {@code /} that opens the line or follows a
     * separator: a whitespace or invisible character, or a quote character ({@code "}, {@code '} or
     * {@code `}). Its name may follow the slash after further whitespace or invisible characters, and
     * runs to the next separator. At the first such command on the line whose
     * {@link #normalize(String) normalised} form is registered, and that is followed by an
     * argument (anything other than whitespace and quote characters), the command is kept and the
     * rest of the line is replaced with {@code ***}. For example, with {@code login} and
     * {@code register} registered:
     * <ul>
     *   <li>{@code Steve issued server command: /register a b} becomes
     *       {@code Steve issued server command: /register ***};</li>
     *   <li>{@code said "/login pw"} becomes {@code said "/login ***};</li>
     *   <li>{@code see http://x/login/y}, {@code //login pw} (a different command) and
     *       {@code typed "/login"} are unchanged.</li>
     * </ul>
     * <b>The redaction is deliberately greedy:</b> everything after the command to the end of the
     * line goes, not just "the arguments", because where a command's arguments end cannot be known
     * for arbitrary plugins' log formats. Losing the tail of a line is acceptable; leaking a
     * password is not. Text with no registered command is returned unchanged (the same instance),
     * and redacting already-redacted text changes nothing. The cost is one pass over the text; no
     * pattern is built from the registered names.
     *
     * @param text the text, possibly {@code null}
     * @return the redacted text, or the text itself when nothing needs redacting
     */
    public String redactText(String text) {
        // findRedactionPoint requires a slash for every registered name, including custom commands.
        if (text == null || names.isEmpty() || text.indexOf('/') < 0) {
            return text;
        }
        StringBuilder out = null;
        int copied = 0;
        int length = text.length();
        int lineStart = 0;
        while (lineStart < length) {
            int lineEnd = lineStart;
            while (lineEnd < length && text.charAt(lineEnd) != '\n' && text.charAt(lineEnd) != '\r') {
                lineEnd++;
            }
            int cut = findRedactionPoint(text, lineStart, lineEnd, false);
            if (cut >= 0) {
                if (out == null) {
                    out = new StringBuilder(length);
                }
                out.append(text, copied, cut).append(REDACTED);
                copied = lineEnd;
            }
            lineStart = lineEnd + 1;
        }
        if (out == null) {
            return text;
        }
        return out.append(text, copied, length).toString();
    }

    /**
     * A snapshot of the registered names, in their normalised form.
     *
     * @return an unmodifiable copy; later registrations do not change it
     */
    public Set<String> registeredNames() {
        return Collections.unmodifiableSet(new TreeSet<>(names));
    }

    /**
     * Finds where one line must be cut: the end of the first registered command that is followed
     * by an argument, or {@code -1} when the line needs no redaction.
     * <p>
     * After a nesting command every later {@code run} counts, because only the server's parser can tell the keyword
     * from an argument that is spelled the same.
     *
     * @param commandLine whether the line is one command, whose slash is optional, rather than free text
     */
    private int findRedactionPoint(String text, int lineStart, int lineEnd, boolean commandLine) {
        boolean nesting = false;
        for (int i = lineStart; i < lineEnd; i++) {
            int start = -1;
            if (commandLine) {
                start = i == lineStart ? nameStart(text, i, lineEnd) : -1;
            } else if (text.charAt(i) == '/' && (i == lineStart || isSeparator(text.codePointBefore(i)))) {
                start = skipBlank(text, i + 1, lineEnd);
            }
            if (start < 0 && nesting && isNestedCommandKeyword(text, i, lineEnd)) {
                start = nameStart(text, i + NESTED_COMMAND_KEYWORD.length(), lineEnd);
            }
            if (start >= 0) {
                int end = nameEnd(text, start, lineEnd, names, longestName.get());
                if (end >= 0 && hasArgument(text, end, lineEnd)) {
                    return end;
                }
                nesting = nesting || nameEnd(text, start, lineEnd, NESTING_COMMANDS, LONGEST_NESTING_COMMAND) >= 0;
            }
        }
        return -1;
    }

    private static boolean isNestedCommandKeyword(String text, int at, int to) {
        int end = at + NESTED_COMMAND_KEYWORD.length();
        return end < to && isBlank(text.codePointBefore(at)) && isBlank(text.codePointAt(end))
                && text.regionMatches(true, at, NESTED_COMMAND_KEYWORD, 0, NESTED_COMMAND_KEYWORD.length());
    }

    /** Where the command name of a command line starts: after its optional slash and any blank around that. */
    private static int nameStart(String text, int from, int to) {
        int start = skipBlank(text, from, to);
        return start < to && text.charAt(start) == '/' ? skipBlank(text, start + 1, to) : start;
    }

    /**
     * Where the command name that starts at {@code from} ends if it is one of the {@code wanted} names, otherwise
     * {@code -1}. No name in {@code wanted} is longer than {@code longest}.
     * <p>
     * Only whitespace certainly ends a name. An invisible or a quote character may end it or belong to it, so the
     * name is looked up at each of them and, failing that, the scan goes on; invisible characters are left out of the
     * name as {@link #normalize(String)} leaves them out of a registered one. The scan stops at a slash after such a
     * character, because the caller treats that as the start of another command; this keeps it linear.
     */
    private static int nameEnd(String text, int from, int to, Set<String> wanted, int longest) {
        StringBuilder name = new StringBuilder();
        boolean afterSeparator = false;
        int i = from;
        while (i < to && !Character.isWhitespace(text.codePointAt(i))) {
            int c = text.codePointAt(i);
            boolean separator = isSeparator(c);
            if (separator && matches(name, wanted, longest)) {
                return i;
            }
            if (c == '/' && afterSeparator) {
                return -1;
            }
            if (c == ':') {
                name.setLength(0);
            } else if (!isBlank(c)) {
                name.appendCodePoint(c);
            }
            afterSeparator = separator;
            i += Character.charCount(c);
        }
        return matches(name, wanted, longest) ? i : -1;
    }

    private static boolean matches(StringBuilder name, Set<String> wanted, int longest) {
        return name.length() <= longest && wanted.contains(name.toString().toLowerCase(Locale.ROOT));
    }

    /**
     * Whether an argument lies in {@code [from, to)}: any character other than whitespace and
     * quote characters, so a closing quote alone is not an argument. An invisible character counts,
     * because leaving one in the text could leave a secret in it.
     */
    private static boolean hasArgument(String text, int from, int to) {
        for (int i = from; i < to; i++) {
            char c = text.charAt(i);
            if (!Character.isWhitespace(c) && !isQuote(c)) {
                return true;
            }
        }
        return false;
    }

    private static int skipBlank(String text, int from, int to) {
        int i = from;
        while (i < to && isBlank(text.codePointAt(i))) {
            i += Character.charCount(text.codePointAt(i));
        }
        return i;
    }

    /** A blank or a quote character: what may precede a command in text and end its name. */
    private static boolean isSeparator(int c) {
        return isQuote(c) || isBlank(c);
    }

    private static boolean isQuote(int c) {
        return c == '"' || c == '\'' || c == '`';
    }

    /**
     * Whether a character shows nothing where a player types it. This covers {@link Character#isWhitespace(int)},
     * the no-break and other spaces it leaves out, control and format characters (zero-width spaces and joiners,
     * direction marks, the byte order mark), and the characters of other categories that Unicode marks
     * {@code Default_Ignorable_Code_Point}, plus the blank Braille pattern. Java has no property for the last group.
     */
    private static boolean isBlank(int c) {
        if (c < 0x80) {
            return c <= ' ' || c == 0x7F;
        }
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || Character.isISOControl(c)
                || Character.getType(c) == Character.FORMAT
                || c == 0x034F                      // combining grapheme joiner
                || c == 0x115F || c == 0x1160       // Hangul jamo fillers
                || c == 0x17B4 || c == 0x17B5       // Khmer inherent vowels
                || c >= 0x180B && c <= 0x180F       // Mongolian variation selectors
                || c == 0x2065
                || c == 0x2800                      // blank Braille pattern
                || c == 0x3164 || c == 0xFFA0       // Hangul fillers
                || c >= 0xFE00 && c <= 0xFE0F       // variation selectors
                || c >= 0xFFF0 && c <= 0xFFF8
                || c >= 0xE0000 && c <= 0xE0FFF;    // tags and supplementary variation selectors
    }
}
