package com.ultikits.ultitools.annotations;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Makes the value of a bean method available as a PlaceholderAPI placeholder, for scoreboards, chat formats and menus
 * of other plugins.
 * <pre>{@code
 * @Service
 * public class CoinPlaceholders {
 *     @Autowired
 *     private CoinService coins;
 *
 *     @Placeholder("coins") // %shop_coins%
 *     public long coins(OfflinePlayer player) {
 *         return coins.of(player.getUniqueId());
 *     }
 *
 *     @Placeholder("top_{rank}") // %shop_top_1%
 *     public String top(int rank) {
 *         return coins.board().nameAt(rank); // null shows as empty text
 *     }
 *
 *     @Placeholder(value = "title", anyThread = true) // only reads memory
 *     public String title(OfflinePlayer player) {
 *         return coins.cachedTitle(player.getUniqueId());
 *     }
 * }
 * }</pre>
 * <p>
 * <b>Have the value ready.</b> Placeholders are asked for all the time. Do not query a database or wait for the network
 * in the method. Every player and plugin can read every placeholder, so do not return private data. Whoever reads a
 * text that players chose, such as a nickname, must treat it as untrusted.
 * <p>
 * <b>Who can use it.</b> Module authors and developers of external plugins connected with
 * {@code UltiToolsAPI.connect(this)} alike. The method must be declared by the class of a singleton bean or one of its
 * superclasses. On a prototype or lazily created bean the annotation has no effect, and nothing is logged. The main class
 * is not a bean, and an annotated method on it refuses the module or plugin at startup.
 * Neither kind needs a dependency on PlaceholderAPI: without that plugin, the declarations are only checked.
 * <p>
 * <b>Threads.</b> By default the method runs only on the server thread. Chat, scoreboard and tab-list plugins often ask
 * from another thread, which must not wait. It gets the text computed when the same placeholder was last asked for, or
 * empty text the first time, and the server thread computes the text again on the next tick. On a scoreboard that asks
 * every second the text is a second old. In a chat prefix, which is asked for once per message, it is always the text of
 * the message before, however long ago that was. Set {@link #anyThread()} for a title or chat prefix, and only read
 * memory in the method, as {@code title} does above.
 * <p>
 * <b>Declaration.</b> Any visibility; not static. The first parameter may be an {@code OfflinePlayer}, or a
 * {@code Player} when the player must be online; without such a player the text is empty and the method is not called.
 * Each further parameter takes the value of one <code>{parameter}</code> of the name, in order, and is a
 * {@code String}, {@code int} or {@code long}. The method returns a {@code String}, {@code int}, {@code long},
 * {@code double} or {@code boolean}, or a wrapper of one. Any other declaration refuses the module or plugin at startup.
 * <p>
 * <b>Text.</b> {@code null}, NaN and infinity become empty text. A {@code double} is rounded half up to at most two
 * decimals, with a dot and without trailing zeros or grouping. A {@code boolean} becomes the word the operator set in
 * PlaceholderAPI, {@code yes} or {@code no} by default. Return a {@code String} for any other format. If the method
 * throws, the text is empty and a warning is logged, at most once a minute for each method.
 * <p>
 * <b>Lifetime.</b> The placeholders are registered after the commands and listeners of the module or plugin, survive
 * {@code /papi reload}, and are gone once it is unloaded, disconnected or disabled. If another expansion already has
 * the prefix, that one keeps working, and a warning says that these placeholders were not registered.
 * Installing or replacing PlaceholderAPI while the server runs, or disabling and enabling it again, needs a restart: the
 * placeholders are not registered again.
 *
 * @since 7.14.0
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Placeholder {

    /**
     * The name after the prefix: {@code coins} for {@code %shop_coins%}. It consists of ASCII letters, digits,
     * {@code _}, {@code -}, {@code .} and {@code :}, whose case is ignored, and of <code>{parameters}</code>, whose
     * values keep their case.
     * <p>
     * The word in the braces is only shown to operators. Two parameters need fixed text between them; the earlier one
     * takes the shortest text that lets the rest of the name match. With <code>between_{a}:{b}</code>,
     * {@code between_x:y:z} gives {@code x} and {@code y:z}. An {@code int} or {@code long} accepts digits with an
     * optional {@code -}, but no {@code +}. Anything else, or a number out of range, is not this placeholder and stays
     * as written. Do not give {@code ??} in a value a meaning; it is reserved for later use.
     * <p>
     * If several names match, one without parameters comes first, then the one with more fixed text, then alphabetical
     * order. Two names of one prefix that differ only in their parameters are refused at startup.
     */
    String value();

    /**
     * The part before the first {@code _}: {@code shop} for {@code %shop_coins%}. It consists of ASCII letters, digits,
     * {@code -} and {@code .}, whose case is ignored. It cannot contain {@code _}, where PlaceholderAPI ends the prefix.
     * <p>
     * By default it is the module or plugin name in lower case with everything but {@code a-z} and {@code 0-9} removed,
     * so {@code My_Shop} gives {@code myshop}. Set it if nothing is left of the name, or to keep the prefix of an
     * expansion that this replaces. {@code player}, {@code server}, {@code math}, {@code vault}, {@code localtime},
     * {@code rel} and {@code ultitools} are reserved.
     */
    String prefix() default "";

    /**
     * Whether the method may run on whichever thread asks. Set it only if the method is safe on every thread, such as
     * one that reads a concurrent map. It may then still be running while the module or plugin is unloaded.
     */
    boolean anyThread() default false;
}
