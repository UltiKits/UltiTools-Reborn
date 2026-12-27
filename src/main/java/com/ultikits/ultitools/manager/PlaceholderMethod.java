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
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.regex.Matcher;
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
    private static final Pattern NAME_PART = Pattern.compile("\\{\\w+}|[^{}]+");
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
    private final Pattern pattern;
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
        this.pattern = patternOf(name, values);
        this.shape = name.toLowerCase(Locale.ROOT).replaceAll("\\{\\w+}", "{}");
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

    private static Pattern patternOf(String name, List<Class<?>> values) {
        StringBuilder regex = new StringBuilder();
        Iterator<Class<?>> types = values.iterator();
        for (Matcher part = NAME_PART.matcher(name); part.find();) {
            regex.append(!part.group().startsWith("{") ? Pattern.quote(part.group())
                    : types.next() == String.class ? "(.+?)" : "(-?[0-9]+?)");
        }
        return Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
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

    /** Returns the arguments of the call that {@code requested} stands for, or null if it is another name. */
    Object @Nullable [] match(String requested) {
        Matcher values = pattern.matcher(requested);
        if (!values.matches()) {
            return null;
        }
        Object[] arguments = new Object[types.length];
        int first = needsPlayer ? 1 : 0;
        for (int index = first; index < types.length; index++) {
            String value = values.group(index - first + 1);
            try {
                arguments[index] = types[index] == int.class ? Integer.valueOf(value)
                        : types[index] == long.class ? Long.valueOf(value) : (Object) value;
            } catch (NumberFormatException outOfRange) {
                return null;
            }
        }
        return arguments;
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
