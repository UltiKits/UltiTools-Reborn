package com.ultikits.ultitools.text.internal;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.TranslatableComponent;
import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * Minecraft's own item and block names in the languages players use. A lookup never waits: the first one for a
 * language starts loading it in the background, and an empty table stands for English until then.
 */
@ApiStatus.Internal
public final class VanillaNames implements AutoCloseable {
    static final long RETRY_NANOS = Duration.ofMinutes(10).toNanos();
    // The excluded words name devices in Windows paths.
    private static final Pattern CODE = Pattern.compile("(?!(?:con|aux|nul|prn)$)[a-z]{2,8}(_[a-z]{2,8})?");
    private static final Pattern ARGUMENT = Pattern.compile("%(?:(\\d{1,2})\\$)?([s%])");
    private static final int MAX_DEPTH = 32;
    private static final int MAX_LANGUAGES = 512;
    private static final int MAX_WAITING = 256;
    /** Minecraft's file for a language written without a region, where that is not the language code repeated. */
    private static final Map<String, String> FILES = Arrays.stream((
            "af_za ar_sa ast_es ba_ru be_by br_fr bs_ba ca_es cbk_zam cs_cz cv_cu cy_gb da_dk el_gr en_us "
            + "eo_uy et_ee eu_es fa_ir fil_ph fra_de fur_it fy_nl ga_ie gd_gb gl_es go_fr got_de hal_ua "
            + "haw_us he_il hi_in hn_no hy_am ig_ng io_en ja_jp jbo_en jv_id ka_ge kk_kz kn_in ko_kr kw_gb "
            + "ky_kg lb_lu lo_la lol_us ms_my nds_de nn_no oc_fr pt_br qcb_es qya_aa ry_ua sah_sah se_no "
            + "sl_si sq_al sr_sp sv_se ta_in tl_ph tlh_aa tt_ru tzo_mx uk_ua val_es vec_it vi_vn vp_vl "
            + "yi_de yo_ng zh_cn zlm_arab").split(" "))
            .collect(Collectors.toUnmodifiableMap(file -> file.substring(0, file.indexOf('_')), file -> file));

    private static volatile @Nullable VanillaNames active;

    /** @param retryAt when to try again, or {@code null} once the answer is final */
    private record Language(Map<String, String> names, @Nullable Long retryAt) {}

    private volatile Map<String, Language> languages = new ConcurrentHashMap<>();
    private final Set<String> waiting = ConcurrentHashMap.newKeySet();
    private final Set<String> reported = ConcurrentHashMap.newKeySet();
    private final LanguageFiles files;
    private final BooleanSupplier enabled;
    private final Predicate<String> drawable;
    private final LongSupplier clock;
    private final Logger logger;
    private final ThreadPoolExecutor worker;
    // A failed download holds back every language.
    private volatile @Nullable Long downloadRetryAt;

    VanillaNames(Path root, String version, LanguageFiles.Source source, BooleanSupplier enabled,
                 Predicate<String> drawable, LongSupplier clock, Logger logger) {
        this.enabled = enabled;
        this.drawable = drawable;
        this.clock = clock;
        this.logger = logger;
        this.files = new LanguageFiles(root, version, source, text -> warnOnce("disk", text));
        // The thread ends when idle.
        this.worker = new ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS, new LinkedBlockingQueue<>(),
                Thread.ofPlatform().daemon().name("UltiTools item names").factory());
        this.worker.allowCoreThreadTimeOut(true);
    }

    /** Creates no file, thread or connection until a name is looked up in a language other than English. */
    public static VanillaNames start(Path root, String version, BooleanSupplier enabled, Predicate<String> drawable,
                                     Logger logger) {
        var names = new VanillaNames(root, version, LanguageFiles.Source.mojang(), enabled, drawable, System::nanoTime, logger);
        active = names;
        return names;
    }

    static void activate(@Nullable VanillaNames names) { active = names; }

    /** The names loaded for a language, empty for English. Safe on any thread. */
    public static Map<String, String> in(Locale locale) {
        var names = active;
        return names == null ? Map.of() : names.lookup(locale);
    }

    /** Anything other than a recognizable "on" means the operator does not want downloads. */
    public static boolean enabled(ConfigurationSection config) {
        if (config.contains("item-names") && !config.isConfigurationSection("item-names")) {
            return false;
        }
        String value = String.valueOf(config.get("item-names.enabled", true));
        return "true".equalsIgnoreCase(value) || "on".equalsIgnoreCase(value);
    }

    Map<String, String> lookup(Locale locale) {
        String code = code(locale);
        if (code == null || "en_us".equals(code) || !enabled.getAsBoolean()) {
            return Map.of();
        }
        var known = languages.get(code);
        if (known == null || known.retryAt() != null && clock.getAsLong() - known.retryAt() >= 0) {
            request(code);
        }
        return known == null ? Map.of() : known.names();
    }

    /** The name of Minecraft's file for a locale, or {@code null} when it cannot have one. */
    static @Nullable String code(Locale locale) {
        String language = locale.getLanguage().toLowerCase(Locale.ROOT);
        String region = locale.getCountry().toLowerCase(Locale.ROOT);
        if ("nb".equals(language)) {
            language = "no";
            region = "no";
        }
        String code = language + "_" + region;
        if (region.isEmpty()) {
            code = FILES.getOrDefault(language, language.length() == 2 ? language + "_" + language : language);
        }
        return CODE.matcher(code).matches() ? code : null;
    }

    private void request(String code) {
        if (waiting.size() >= MAX_WAITING || !waiting.add(code)) {
            return;
        }
        try {
            worker.execute(() -> load(code));
        } catch (RejectedExecutionException closed) {
            waiting.remove(code);
        }
    }

    private void load(String code) {
        // A reload replaces the map, so a load that started before it cannot bring old texts back.
        var target = languages;
        try {
            // The operator may have switched names off while this language waited for another one.
            if (!enabled.getAsBoolean()) {
                return;
            }
            if (target.size() >= MAX_LANGUAGES) {
                target.values().removeIf(language -> language.names().isEmpty());
            }
            target.put(code, read(code, target));
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } finally {
            waiting.remove(code);
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException") // Any failure has to wait before the next attempt.
    private Language read(String code, Map<String, Language> target) throws InterruptedException {
        Long retryAt = downloadRetryAt;
        boolean online = retryAt == null || clock.getAsLong() - retryAt >= 0;
        try {
            var loaded = files.read(code, online);
            if (loaded == null) {
                return new Language(Map.of(), retryAt);
            }
            reported.remove(code);
            if (loaded.downloaded()) {
                downloadRetryAt = null;
                reported.remove("download");
            }
            return new Language(drawable(loaded.texts()), null);
        } catch (LanguageFiles.BadCustomFile bad) {
            warnOnce(code, bad.getMessage() + ". Item names in this language stay English.");
            return new Language(Map.of(), clock.getAsLong() + RETRY_NANOS);
        } catch (IOException | RuntimeException failure) {
            retryAt = clock.getAsLong() + RETRY_NANOS;
            downloadFailed(failure, retryAt, target);
            return new Language(Map.of(), retryAt);
        }
    }

    /** A reload allows a new attempt at once, so a download that started before it must not hold that back. */
    private synchronized void downloadFailed(Exception failure, long retryAt, Map<String, Language> target) {
        if (target != languages) {
            return;
        }
        downloadRetryAt = retryAt;
        String reason = failure instanceof IOException ? failure.getMessage() : failure.toString();
        warnOnce("download", "Cannot download Minecraft's item names, so they stay English for now. "
                + reason + ". UltiTools tries again after 10 minutes. To stop this, set"
                + " item-names.enabled to false or supply the file in item-names/custom.");
    }

    /** One name that the panel fonts cannot draw would turn the whole page into a plain dialog. */
    private Map<String, String> drawable(Map<String, String> texts) {
        var result = new HashMap<String, String>();
        texts.forEach((key, text) -> {
            if (drawable.test(text)) {
                result.put(key, text);
            }
        });
        // Mostly English with a few translated names would be harder to read than English alone.
        return result.size() * 2 < texts.size() ? Map.of() : Map.copyOf(result);
    }

    private void warnOnce(String subject, String text) {
        if (reported.add(subject)) {
            logger.warning(text);
        }
    }

    /** Forgets what was loaded, so that changed files and settings apply. */
    public synchronized void reload() {
        reported.clear();
        downloadRetryAt = null;
        languages = new ConcurrentHashMap<>();
    }

    @Override
    public void close() {
        if (active == this) {
            active = null;
        }
        worker.shutdownNow();
        try {
            worker.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** Waits for the loads requested so far. */
    void awaitIdle() throws InterruptedException {
        while (!waiting.isEmpty()) {
            TimeUnit.MILLISECONDS.sleep(2);
        }
    }

    boolean isStopped() { return worker.isTerminated(); }

    /** The plain text of a component in the given names, or {@code null} when one part has no name there. */
    public static @Nullable String translate(Component component, Map<String, String> names) {
        return translate(component, names, 0);
    }

    private static @Nullable String translate(Component component, Map<String, String> names, int depth) {
        String own = null;
        if (depth <= MAX_DEPTH) {
            own = switch (component) {
                case TextComponent text -> text.content();
                case TranslatableComponent key -> format(key, names, depth);
                default -> null;
            };
        }
        if (own == null) {
            return null;
        }
        var result = new StringBuilder(own);
        for (var child : component.children()) {
            String text = translate(child, names, depth + 1);
            if (text == null) {
                return null;
            }
            result.append(text);
        }
        return result.toString();
    }

    private static @Nullable String format(TranslatableComponent key, Map<String, String> names, int depth) {
        String pattern = names.get(key.key());
        if (pattern == null) {
            return null;
        }
        var matcher = ARGUMENT.matcher(pattern);
        var result = new StringBuilder();
        int next = 0;
        while (matcher.find()) {
            String value = "%";
            if ("s".equals(matcher.group(2))) {
                int index = matcher.group(1) == null ? next++ : Integer.parseInt(matcher.group(1)) - 1;
                boolean present = index >= 0 && index < key.arguments().size();
                value = present ? translate(key.arguments().get(index).asComponent(), names, depth + 1) : "";
            }
            if (value == null) {
                return null;
            }
            matcher.appendReplacement(result, Matcher.quoteReplacement(value));
        }
        return matcher.appendTail(result).toString();
    }
}
