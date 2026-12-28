package com.ultikits.ultitools.exceptions;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.ExceptionTexts;
import java.util.Objects;

/**
 * Says "no, because ..." to whoever asked, from any depth of a command, a service or a button:
 * {@code throw Refusal.of(messages.text("home.limit_reached", Arg.number("max", max)))}. The recipient reads
 * the text in their own language, without an error prefix, a log entry or an error report. It works the same
 * in modules and in external plugins connected with {@code UltiToolsAPI.connect(this)}.
 *
 * <p><b>Answered by the framework:</b>
 * <ul>
 *   <li>{@code @CmdMapping} methods, synchronous or asynchronous, and {@code executeCommand} overrides. A
 *       method that refuses leaves no {@code @CmdCD} cooldown, and validators receive {@code onRefused}.</li>
 *   <li>{@link com.ultikits.ultitools.command.BrigadierCommand} trees, but not across a redirect to another tree.</li>
 *   <li>{@link com.ultikits.ultitools.ui.GridAction}s and declarative click handlers; the screen stays open.</li>
 *   <li>Actions of a {@link com.ultikits.ultitools.ui.UiPage}, including exceptional completion of the
 *       returned stage. The session ends as interrupted.</li>
 * </ul>
 * A refusal passed on by reflection, {@code future.join()} or {@code future.get()} is recognized. Inside any
 * other exception it is an ordinary failure.
 *
 * <p><b>Not answered, an ordinary exception there:</b> scheduled tasks, event listeners, callbacks on
 * {@code UiSession#result()} (the answer to a {@code Confirm} or {@code Form}, or a closed screen), and the
 * callbacks of a {@code SlotContainer} for storing and taking items. Catch it and send {@link #getText()}
 * yourself. A {@code TypeParser} throws {@code TypeParseException.localized} instead.
 *
 * <p><b>Lost, without a message or a log entry:</b> a refusal in a callback of a future outside a page action's returned stage, unless the command calls
 * {@code join()}, which belongs in an asynchronous command. Returning the future is not enough. Without
 * {@code join()}, send the text in the callback.
 *
 * <p><b>On the way out:</b> {@code @Transactional} rolls back unless {@code noRollbackFor = Refusal.class};
 * {@code @ExceptionCatch} lets it pass unless its {@code value} names {@code Refusal.class}, and the type of the
 * wrapper if a future passed it on. Your own {@code catch (Exception e)} does catch it. It has no cause, because
 * it is not for failures: throw a lost database connection as it is. Failures suppressed on it, such as a failed
 * rollback, are logged.
 *
 * @since 7.13.0
 */
public final class Refusal extends RuntimeException {
    private static final long serialVersionUID = 1L;

    // Text is not serializable; a deserialized exception keeps the plain message.
    private final transient Text text;

    private Refusal(Text text) {
        super(ExceptionTexts.message(text), null); // the explicit null also makes initCause fail
        this.text = text;
    }

    /**
     * Creates a refusal to throw. A translated {@link Text} may use a key of any published catalogue;
     * {@link Text#plain(String)} gives a fixed sentence.
     *
     * @param text the sentence for whoever asked
     * @return a new refusal, whose message is the plain text of a literal, the key of a translated text, or the text of a
     *         {@link com.ultikits.ultitools.text.ConfigText} as the operator wrote it
     * @since 7.13.0
     */
    public static Refusal of(Text text) {
        return new Refusal(Objects.requireNonNull(text, "text"));
    }

    /**
     * Gets the sentence for whoever asked.
     *
     * @return the text; null only after deserialization
     * @since 7.13.0
     */
    public Text getText() {
        return text;
    }
}
