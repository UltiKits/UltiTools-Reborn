package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.annotations.Placeholder;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.utils.ReflectionUtil;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * The {@link Placeholder} methods of one module or connected external plugin.
 * <p>
 * Only {@link PlaceholderApiExpansion} refers to PlaceholderAPI, and it is not loaded unless that plugin is enabled.
 */
@ApiStatus.Internal
final class HostPlaceholders {
    /** The expansions that the framework downloads, PlaceholderAPI's relational prefix, and the framework's own name. */
    private static final Set<String> RESERVED =
            Set.of("player", "server", "math", "vault", "localtime", "rel", "ultitools");
    /** Texts kept for other threads. */
    private static final int MAX_TEXTS = 10_000;

    private final String hostName;
    private final String hostVersion;
    /** By prefix, in the order in which names are tried. Empty once closed, which releases the beans. */
    private volatile Map<String, List<PlaceholderMethod>> methods;
    private final Supplier<TaskContext> serverThread;
    /** Set before PlaceholderAPI can ask. */
    private volatile PlaceholderTexts texts;

    /** Refuses a host with a declaration that the framework could not serve, whether or not PlaceholderAPI is there. */
    @SuppressWarnings("PMD.CompareObjectsWithEquals") // The owner token is the main-class instance itself.
    HostPlaceholders(PluginHost host, Collection<Object> beans) {
        hostName = host.name();
        hostVersion = host.version();
        serverThread = () -> host.manager().getTaskManager().schedulerFor(host.ownerToken(), host.name()).global();
        refuseOnMainClass(host.sourceType());
        Map<String, List<PlaceholderMethod>> found = new TreeMap<>();
        Map<String, PlaceholderMethod> shapes = new HashMap<>();
        for (Object bean : beans) {
            if (bean == host.ownerToken()) {
                continue;
            }
            for (Method method : annotated(bean.getClass())) {
                PlaceholderMethod placeholder = new PlaceholderMethod(bean, method);
                String prefix = prefixOf(method);
                PlaceholderMethod same = shapes.putIfAbsent(prefix + "_" + placeholder.shape(), placeholder);
                if (same != null) {
                    throw PlaceholderMethod.refusal(method, "answers the same placeholders as " + same + ": %" + prefix
                            + "_" + placeholder.name() + "%");
                }
                found.computeIfAbsent(prefix, ignored -> new ArrayList<>()).add(placeholder);
            }
        }
        found.values().forEach(list -> list.sort(PlaceholderMethod.MOST_SPECIFIC_FIRST));
        methods = found;
    }

    private static Method[] annotated(Class<?> type) {
        return ReflectionUtil.getMethods(type, method -> method.isAnnotationPresent(Placeholder.class));
    }

    private static void refuseOnMainClass(Class<?> mainClass) {
        Method[] misplaced;
        try {
            misplaced = annotated(mainClass);
        } catch (LinkageError unreadable) {
            // An external plugin may mention an absent soft dependency in its main class and still work.
            return;
        }
        if (misplaced.length > 0) {
            throw PlaceholderMethod.refusal(misplaced[0], "is on the main class, which is not a bean; move it to a "
                    + "@Service class");
        }
    }

    private String prefixOf(Method method) {
        String declared = method.getAnnotation(Placeholder.class).prefix();
        String prefix = (declared.isEmpty() ? hostName.replaceAll("[^A-Za-z0-9]", "") : declared).toLowerCase(Locale.ROOT);
        if (prefix.isEmpty()) {
            throw PlaceholderMethod.refusal(method, "has no prefix, because the name \"" + hostName
                    + "\" contains no letter a-z or digit; set @Placeholder(prefix = ...)");
        }
        if (!declared.matches("[A-Za-z0-9.-]*")) {
            throw PlaceholderMethod.refusal(method, "has the prefix \"" + declared + "\"; use letters, digits, - and ."
                    + (declared.contains("_") ? " PlaceholderAPI ends the prefix at the first _, so it cannot contain one."
                    : ""));
        }
        if (RESERVED.contains(prefix)) {
            throw PlaceholderMethod.refusal(method, "has the reserved prefix \"" + prefix
                    + "\"; set another one with @Placeholder(prefix = ...)");
        }
        return prefix;
    }

    /** Registers with PlaceholderAPI if it is enabled, and records the inverse. A failure is only logged. */
    void register(RegistrationLedger ledger) {
        Plugin placeholderApi = Bukkit.getPluginManager().getPlugin("PlaceholderAPI");
        if (methods.isEmpty() || placeholderApi == null || !placeholderApi.isEnabled()) {
            return;
        }
        texts = new PlaceholderTexts(serverThread.get(), MAX_TEXTS);
        for (String prefix : methods.keySet()) {
            try {
                PlaceholderApiExpansion.register(this, prefix, ledger.forStep("withdraw placeholders"));
            } catch (Exception | LinkageError failure) {
                warnNotRegistered(prefix, failure);
            }
        }
        ledger.push("close placeholders", this::close);
    }

    void warnNotRegistered(String prefix, @Nullable Throwable failure) {
        warn(hostName + " could not register %" + prefix + "_…% with PlaceholderAPI. Restart the server.", failure);
    }

    static void warn(String message, @Nullable Throwable failure) {
        Bukkit.getLogger().log(Level.WARNING, "[UltiTools-API] " + message, failure);
    }

    String hostName() { return hostName; }
    String hostVersion() { return hostVersion; }

    List<String> placeholders(String prefix) {
        return methods.getOrDefault(prefix, List.of()).stream()
                .map(placeholder -> "%" + prefix + "_" + placeholder.name() + "%").toList();
    }

    /**
     * Returns the text for a placeholder, on any thread.
     *
     * @param requested what follows the prefix and its {@code _}
     * @param words     the operator's words for true and false
     * @return null if no method has that name, which leaves the placeholder as written
     */
    @Nullable String answer(String prefix, @Nullable OfflinePlayer player, String requested,
            Function<Boolean, String> words) {
        for (PlaceholderMethod placeholder : methods.getOrDefault(prefix, List.of())) {
            Object[] arguments = placeholder.match(requested);
            if (arguments != null) {
                return placeholder.accepts(player) ? answer(prefix, placeholder, player, arguments, words) : "";
            }
        }
        return null;
    }

    private String answer(String prefix, PlaceholderMethod placeholder, @Nullable OfflinePlayer player,
            Object[] arguments, Function<Boolean, String> words) {
        if (placeholder.anyThread()) {
            return call(prefix, placeholder, player, arguments, words);
        }
        var request = new PlaceholderTexts.Request(placeholder,
                placeholder.needsPlayer() ? player.getUniqueId() : null, Arrays.asList(arguments));
        if (Bukkit.isPrimaryThread()) {
            String text = call(prefix, placeholder, player, arguments, words);
            texts.update(request, text);
            return text;
        }
        // The player may leave before the next tick. Then the last text stays, for when they come back.
        return texts.lastAndRefresh(request, () -> methods.isEmpty() || !placeholder.accepts(player) ? null
                : call(prefix, placeholder, player, arguments, words));
    }

    private String call(String prefix, PlaceholderMethod placeholder, @Nullable OfflinePlayer player, Object[] arguments,
            Function<Boolean, String> words) {
        try {
            return placeholder.call(player, arguments, words);
        } catch (StackOverflowError endless) {
            // Unlike other JVM errors, endless recursion in one method leaves the stack usable again here.
            return failed(prefix, placeholder, endless);
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (Throwable failure) { // NOPMD - a broken method must not break the text that shows its placeholder
            return failed(prefix, placeholder, failure);
        }
    }

    private String failed(String prefix, PlaceholderMethod placeholder, Throwable failure) {
        // A method on another thread can fail because its host is being unloaded.
        if (!methods.isEmpty() && placeholder.mayLogFailure()) {
            warn(hostName + ": %" + prefix + "_" + placeholder.name() + "% failed in " + placeholder
                    + " and shows as empty text. Further failures of it are not logged for one minute.", failure);
        }
        return "";
    }

    private void close() {
        methods = Map.of();
        texts.close();
    }
}
