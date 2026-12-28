package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.annotations.Placeholder;
import com.ultikits.ultitools.aop.ProxyFactory;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.BitSet;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** One checked {@link Placeholder} method: the names it answers, and its value as text. */
@ApiStatus.Internal
final class PlaceholderMethod {
    /** The order in which names are tried, so that the most specific one answers. */
    static final Comparator<PlaceholderMethod> MOST_SPECIFIC_FIRST = Comparator
            .comparing(PlaceholderMethod::hasParameters)
            .thenComparing(PlaceholderMethod::fixedText, Comparator.comparingInt(String::length).reversed())
            .thenComparing(placeholder -> placeholder.name.toLowerCase(Locale.ROOT));

    private static final Pattern NAME = Pattern.compile("(?:[A-Za-z0-9_.:-]|\\{[A-Za-z0-9_]+})+");
    private static final Set<Class<?>> RETURN_TYPES = Set.of(String.class, int.class, Integer.class, long.class,
            Long.class, double.class, Double.class, boolean.class, Boolean.class);
    private static final Set<Class<?>> VALUE_TYPES = Set.of(String.class, int.class, long.class);
    private static final long QUIET_NANOS = TimeUnit.MINUTES.toNanos(1);

    /** When the next failure may be logged. */
    final AtomicLong quietUntil = new AtomicLong(System.nanoTime());
    private final Object bean;
    private final Method method;
    private final String name;
    private final boolean anyThread;
    private final Class<?>[] types;
    private final boolean needsPlayer;
    /** What stands before, between and after the parameters, in lower case and possibly empty. */
    private final String[] fixed;
    private final String shape;

    PlaceholderMethod(Object bean, Method method) {
        Placeholder declared = method.getAnnotation(Placeholder.class);
        this.bean = bean;
        this.method = method;
        this.name = declared.value();
        this.anyThread = declared.anyThread();
        this.types = method.getParameterTypes();
        this.needsPlayer = types.length > 0 && OfflinePlayer.class.isAssignableFrom(types[0]);
        requireNameAndReturnType();
        List<Class<?>> values = List.of(types).subList(needsPlayer ? 1 : 0, types.length);
        if (!hasSupportedPlayer() || !VALUE_TYPES.containsAll(values)
                || values.size() != name.chars().filter(character -> character == '{').count()) {
            throw refusal(method, "must take an optional OfflinePlayer or Player and then one String, int or long for each "
                    + "{parameter} of the name \"" + name + "\"");
        }
        this.shape = name.toLowerCase(Locale.ROOT).replaceAll("\\{\\w+}", "{}");
        this.fixed = shape.split("\\{}", -1);
        method.setAccessible(true); // NOPMD - placeholder methods may have any visibility
    }

    private boolean hasSupportedPlayer() {
        return !needsPlayer || types[0] == OfflinePlayer.class || types[0] == Player.class;
    }

    private void requireNameAndReturnType() {
        if (Modifier.isStatic(method.getModifiers())) {
            throw refusal(method, "must not be static");
        }
        if (!RETURN_TYPES.contains(method.getReturnType())) {
            throw refusal(method, "must return a String, int, long, double or boolean");
        }
        if (!NAME.matcher(name).matches() || name.contains("}{")) {
            throw refusal(method, "has the name \"" + name + "\"; use letters, digits, _, -, ., : and {parameters}, "
                    + "with fixed text between two parameters");
        }
    }

    static PluginModuleException refusal(Method method, String problem) {
        return new PluginModuleException(ErrorCode.INVALID_ARGUMENT, "@Placeholder method '" + method.getName()
                + "' on " + ProxyFactory.unwrap(method.getDeclaringClass()).getName() + " " + problem);
    }

    String name() { return name; }
    boolean anyThread() { return anyThread; }
    /** The name without what operators cannot tell apart: letter case, and the words and types of its parameters. */
    String shape() { return shape; }
    private boolean hasParameters() { return shape.contains("{}"); }
    private String fixedText() { return shape.replace("{}", ""); }

    /**
     * Returns the arguments of the call that {@code requested} stands for, or null if it is another name. An earlier
     * parameter takes the shortest text that lets the rest match.
     * <p>
     * Players may choose the text, so this never goes back over it: from the last parameter to the first, it notes where
     * the rest of the name matches.
     */
    Object @Nullable [] match(String requested) {
        if (!isAt(requested, 0, fixed[0])) {
            return null;
        }
        if (!hasParameters()) {
            return requested.length() == fixed[0].length() ? new Object[types.length] : null;
        }
        BitSet[] ends = valueEnds(requested);
        return startsOf(valueType(0), requested, ends[0]).get(fixed[0].length()) ? arguments(requested, ends) : null;
    }

    private Class<?> valueType(int index) { return types[needsPlayer ? index + 1 : index]; }

    /** For each parameter, where its value can end so that the rest of the name matches. */
    private BitSet[] valueEnds(String requested) {
        BitSet[] ends = new BitSet[fixed.length - 1];
        int last = ends.length - 1;
        ends[last] = new BitSet();
        int lastEnd = requested.length() - fixed[last + 1].length();
        if (isAt(requested, lastEnd, fixed[last + 1])) {
            ends[last].set(lastEnd);
        }
        for (int index = last; index > 0; index--) {
            ends[index - 1] = endsBefore(requested, fixed[index], startsOf(valueType(index), requested, ends[index]));
        }
        return ends;
    }

    /** Takes the shortest value for each parameter in turn. Null if a number is out of range. */
    private Object @Nullable [] arguments(String requested, BitSet[] ends) {
        Object[] arguments = new Object[types.length];
        int start = fixed[0].length();
        for (int index = 0; index < ends.length; index++) {
            boolean negative = valueType(index) != String.class && requested.charAt(start) == '-';
            int end = ends[index].nextSetBit(start + (negative ? 2 : 1));
            Object value = value(valueType(index), requested.substring(start, end));
            if (value == null) {
                return null;
            }
            arguments[types.length - ends.length + index] = value;
            start = end + fixed[index + 1].length();
        }
        return arguments;
    }

    private static @Nullable Object value(Class<?> type, String text) {
        try {
            if (type == int.class) {
                return Integer.valueOf(text);
            }
            return type == long.class ? Long.valueOf(text) : text;
        } catch (NumberFormatException outOfRange) {
            return null;
        }
    }

    /** Where a value can start, given where it can end. */
    private static BitSet startsOf(Class<?> type, String requested, BitSet ends) {
        BitSet starts = new BitSet();
        if (type == String.class) {
            starts.set(0, Math.max(0, ends.length() - 1));
            return starts;
        }
        int digitsEnd = requested.length();
        for (int start = requested.length() - 1; start >= 0; start--) {
            char character = requested.charAt(start);
            boolean digit = character >= '0' && character <= '9';
            if (digit || character == '-') {
                int end = ends.nextSetBit(start + (digit ? 1 : 2));
                starts.set(start, end >= 0 && end <= digitsEnd);
            }
            digitsEnd = digit ? digitsEnd : start;
        }
        return starts;
    }

    /** Where the fixed text starts that ends at one of {@code starts}. */
    private static BitSet endsBefore(String requested, String text, BitSet starts) {
        BitSet ends = new BitSet();
        for (int start = starts.nextSetBit(text.length()); start >= 0; start = starts.nextSetBit(start + 1)) {
            ends.set(start - text.length(), isAt(requested, start - text.length(), text));
        }
        return ends;
    }

    /** Ignores the case of ASCII letters only, whatever the server's language. */
    private static boolean isAt(String requested, int start, String lowerCaseText) {
        if (start < 0 || start + lowerCaseText.length() > requested.length()) {
            return false;
        }
        for (int index = 0; index < lowerCaseText.length(); index++) {
            char character = requested.charAt(start + index);
            if ((character >= 'A' && character <= 'Z' ? character + ('a' - 'A') : character) != lowerCaseText.charAt(index)) {
                return false;
            }
        }
        return true;
    }

    boolean needsPlayer() { return needsPlayer; }

    /** Whether there is the player that the method needs, if any. */
    boolean accepts(@Nullable OfflinePlayer player) {
        return !needsPlayer || player != null && (types[0] == OfflinePlayer.class || player.isOnline());
    }

    /** Calls the method on this thread for a player that it {@link #accepts}, with the result of {@link #match}. */
    String call(@Nullable OfflinePlayer player, Object[] matched, Function<Boolean, String> words) throws Throwable {
        Object[] arguments = matched.clone();
        if (needsPlayer) {
            arguments[0] = types[0] == Player.class ? player.getPlayer() : player;
            if (arguments[0] == null) {
                return ""; // The player left while another thread was asking.
            }
        }
        try {
            return text(method.invoke(bean, arguments), words);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        }
    }

    private static String text(@Nullable Object value, Function<Boolean, String> words) {
        if (value instanceof Boolean word) {
            return words.apply(word);
        }
        if (value instanceof Double number) {
            return Double.isFinite(number) ? BigDecimal.valueOf(number).setScale(2, RoundingMode.HALF_UP)
                    .stripTrailingZeros().toPlainString() : "";
        }
        return value == null ? "" : value.toString();
    }

    /** Whether a failure may be logged now. If so, later ones are not for a minute. */
    boolean mayLogFailure() {
        long now = System.nanoTime();
        long until = quietUntil.get();
        return now - until >= 0 && quietUntil.compareAndSet(until, now + QUIET_NANOS);
    }

    @Override public String toString() {
        return ProxyFactory.unwrap(bean.getClass()).getSimpleName() + "#" + method.getName();
    }
}
