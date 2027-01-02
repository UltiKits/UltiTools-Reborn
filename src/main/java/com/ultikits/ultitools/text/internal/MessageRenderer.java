package com.ultikits.ultitools.text.internal;

import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.ConfigText;
import com.ultikits.ultitools.text.LocaleResolver;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.compat.ChoicePattern;
import java.math.BigDecimal;
import java.math.MathContext;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.NumberFormat;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** The single locale-aware lookup and argument formatting implementation. */
@ApiStatus.Internal
public final class MessageRenderer {
    private static final String INVALID_FORMAT = "Invalid format for {0} in {1}, argument {2}";
    private static final int REPORTED_TEXTS_MAX = 500;
    /** The most digits a {@code double} has before the decimal point. */
    private static final int MAX_INTEGER_DIGITS = 309;
    private final Function<String, @Nullable Catalogue> catalogues;
    private final LocaleResolver resolver;
    private final Logger logger;
    private final Set<MessageKey> reported = ConcurrentHashMap.newKeySet();
    private final Set<BadFormat> reportedFormats = ConcurrentHashMap.newKeySet();
    private final Set<BadText> reportedTexts = ConcurrentHashMap.newKeySet();

    /** Creates a renderer over immutable catalogue snapshots. */
    public MessageRenderer(Function<String, @Nullable Catalogue> catalogues, LocaleResolver resolver, Logger logger) {
        this.catalogues = catalogues;
        this.resolver = resolver;
        this.logger = logger;
    }

    /** Renders a text of any kind in the requested locale. */
    public Component render(Text text, Locale locale) {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(locale, "locale");
        if (text instanceof Text.Literal literal) {
            return literal.component();
        }
        if (text instanceof ConfigText config) {
            return configText(config, locale);
        }
        Text.Translated translated = (Text.Translated) text;
        Catalogue catalogue = catalogues.apply(translated.key().namespace());
        Catalogue.Match match = catalogue == null ? null : lookup(catalogue, translated.key().path(), locale);
        if (match == null) {
            if (reported.add(translated.key())) {
                log("Missing message {0} for {1}", translated.key().translationKey(), locale, null, null);
            }
            return Component.text(translated.key().translationKey());
        }
        String template = match.template();
        CatalogueTags tags = new CatalogueTags();
        if (translated.args().isEmpty()) {
            try {
                return catalogue.argumentFree(match, entry -> parse(entry, translated.key(), tags, tags));
            } catch (RuntimeException malformed) {
                reportFormat(translated.key(), match.locale(), "template", malformed);
                return Component.text(template);
            }
        }
        List<TagResolver> arguments = new ArrayList<>();
        for (Arg arg : translated.args()) {
            arguments.add(argumentResolver(arg, locale,
                    malformed -> reportFormat(translated.key(), match.locale(), arg.name(), malformed)));
        }
        try {
            // Adventure gives the last-added resolver priority, including over built-in tags.
            return parse(match, translated.key(), tags, TagResolver.resolver(tags, TagResolver.resolver(arguments)));
        } catch (RuntimeException malformed) {
            reportFormat(translated.key(), match.locale(), "template", malformed);
            return Component.text(template);
        }
    }

    private Component parse(Catalogue.Match match, MessageKey key, CatalogueTags tags, TagResolver resolver) {
        Component result = MiniMessage.builder().tags(resolver).build().deserialize(match.template());
        if (tags.failure() != null) {
            reportFormat(key, match.locale(), "template", tags.failure());
        }
        return result;
    }

    private Component configText(ConfigText text, Locale locale) {
        List<TagResolver> tags = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (Arg arg : text.args()) {
            names.add(arg.name());
            tags.add(argumentResolver(arg, locale, malformed -> reportConfigText(text.raw(), locale, arg.name(), malformed)));
        }
        TagResolver placeholders = TagResolver.resolver(tags);
        // The operator does not know the author's names, so here a built-in tag comes before an argument of the same name.
        tags.add(ConfigTextTags.ALL);
        try {
            return ConfigTextMarkup.render(text.raw(), names, TagResolver.resolver(tags), placeholders);
        } catch (RuntimeException malformed) {
            reportConfigText(text.raw(), locale, "template", malformed);
            return Component.text(text.raw());
        }
    }

    private TagResolver argumentResolver(Arg arg, Locale locale, Consumer<RuntimeException> report) {
        return TagResolver.resolver(arg.name(), (arguments, context) -> {
            try {
                return Tag.selfClosingInserting(formatArgument(arg, locale, arguments, context));
            } catch (RuntimeException malformed) {
                report.accept(malformed);
                return Tag.selfClosingInserting(safeDefault(arg, locale));
            }
        });
    }

    /** One warning for each argument in a catalogue language; the locale names the language file to correct. */
    private void reportFormat(MessageKey key, Locale locale, String argument, RuntimeException malformed) {
        if (reportedFormats.add(new BadFormat(key, locale, argument))) {
            log(INVALID_FORMAT, key.translationKey(), locale, argument, malformed);
        }
    }

    /** One warning for each text, whatever the language; the number is limited because an author can make up any text. */
    private void reportConfigText(String raw, Locale locale, String argument, RuntimeException malformed) {
        if (reportedTexts.size() < REPORTED_TEXTS_MAX && reportedTexts.add(new BadText(raw, argument))) {
            String line = raw.replaceAll("[\\s\\p{Cntrl}]+", " ");
            log(INVALID_FORMAT, "configuration text '" + (line.length() > 100 ? line.substring(0, 100) + "..." : line) + "'",
                    locale, argument, malformed);
        }
    }

    private void log(String message, String source, Locale locale, @Nullable String argument,
            @Nullable Throwable failure) {
        LogRecord record = new LogRecord(Level.WARNING, message);
        record.setLoggerName(logger.getName());
        record.setParameters(new Object[] {source, locale.toLanguageTag(), argument});
        record.setThrown(failure);
        logger.log(record);
    }

    private Component formatArgument(Arg arg, Locale locale, ArgumentQueue arguments, Context context) {
        if (arg instanceof Arg.Numeric numeric) {
            return number(numeric, locale, arguments, context);
        }
        String pattern = arguments.hasNext() ? arguments.pop().value() : null;
        if (arguments.hasNext()) {
            throw new IllegalArgumentException("Unexpected format argument");
        }
        if (pattern == null) {
            return defaultValue(arg, locale);
        }
        if (arg instanceof Arg.Moment moment) {
            return Component.text(DateTimeFormatter.ofPattern(pattern, locale).format(temporal(moment)));
        }
        throw new IllegalArgumentException("This argument kind takes no format");
    }

    private Component number(Arg.Numeric numeric, Locale locale, ArgumentQueue arguments, Context context) {
        if (!arguments.hasNext()) {
            return defaultValue(numeric, locale);
        }
        String pattern = arguments.pop().value();
        if ("choice".equals(pattern)) {
            return choice(numeric, arguments, context);
        }
        Locale symbols = locale;
        if (arguments.hasNext()) {
            symbols = Locale.forLanguageTag(pattern);
            pattern = arguments.pop().value();
        }
        if (arguments.hasNext() || (!pattern.contains("#") && !pattern.contains("0"))) {
            throw new IllegalArgumentException("Number pattern expected");
        }
        return Component.text(format(new DecimalFormat(pattern, DecimalFormatSymbols.getInstance(symbols)), numeric.value()));
    }

    /** Formats a number; a decimal with more than 309 digits before the point uses scientific notation. */
    private static String format(NumberFormat format, Number value) {
        if (value instanceof BigDecimal decimal && decimal.signum() != 0
                && (long) decimal.precision() - decimal.scale() > MAX_INTEGER_DIGITS) {
            // Rounding leaves a negative scale, for which toString always writes an exponent.
            return decimal.round(new MathContext(MAX_INTEGER_DIGITS)).toString();
        }
        return format.format(value);
    }

    private static Component choice(Arg.Numeric numeric, ArgumentQueue arguments, Context context) {
        if (!arguments.hasNext()) {
            throw new IllegalArgumentException("Choice pattern expected");
        }
        String pattern = arguments.pop().value();
        if (arguments.hasNext()) {
            throw new IllegalArgumentException("Unexpected choice argument");
        }
        return context.deserialize(ChoicePattern.parse(pattern).format(numeric.value().doubleValue()));
    }

    private Component safeDefault(Arg arg, Locale locale) {
        try {
            return defaultValue(arg, locale);
        } catch (RuntimeException unusable) {
            Object value = switch (arg) {
                case Arg.Unparsed unparsed -> unparsed.value();
                case Arg.Numeric numeric -> numeric.value();
                case Arg.Moment moment -> moment.value();
                case Arg.Span span -> span.value();
                case Arg.Localized localized -> localized.value();
            };
            return Component.text(String.valueOf(value));
        }
    }

    private Component defaultValue(Arg arg, Locale locale) {
        return switch (arg) {
            case Arg.Unparsed unparsed -> Component.text(unparsed.value());
            case Arg.Numeric numeric -> Component.text(format(NumberFormat.getNumberInstance(locale), numeric.value()));
            case Arg.Moment moment -> Component.text(defaultTimeFormat(temporal(moment)).withLocale(locale).format(temporal(moment)));
            case Arg.Span span -> duration(span.value(), locale);
            case Arg.Localized localized -> render(localized.value(), locale);
        };
    }

    private Component duration(Duration value, Locale locale) {
        // A negative Duration stores a rounded-down second count; undo that so both signs drop the fraction.
        Duration whole = Duration.ofSeconds(value.isNegative() && value.getNano() > 0 ? value.getSeconds() + 1 : value.getSeconds());
        List<Component> units = new ArrayList<>();
        addUnit(units, FrameworkKeys.DURATION_DAYS, whole.toDaysPart(), locale);
        addUnit(units, FrameworkKeys.DURATION_HOURS, whole.toHoursPart(), locale);
        addUnit(units, FrameworkKeys.DURATION_MINUTES, whole.toMinutesPart(), locale);
        if (units.isEmpty() || whole.toSecondsPart() != 0) {
            units.add(unit(FrameworkKeys.DURATION_SECONDS, whole.toSecondsPart(), locale));
        }
        Component joined = Component.join(JoinConfiguration.separator(Component.space()), units);
        return whole.isNegative() ? Component.text("-").append(joined) : joined;
    }

    private void addUnit(List<Component> units, MessageKey key, long amount, Locale locale) {
        if (amount != 0) {
            units.add(unit(key, amount, locale));
        }
    }

    private Component unit(MessageKey key, long amount, Locale locale) {
        return render(Text.of(key, Arg.number("count", Math.abs(amount))), locale);
    }

    private static DateTimeFormatter defaultTimeFormat(TemporalAccessor value) {
        boolean date = value.isSupported(ChronoField.EPOCH_DAY);
        boolean time = value.isSupported(ChronoField.HOUR_OF_DAY);
        if (date && time) {
            return DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM);
        }
        return time ? DateTimeFormatter.ofLocalizedTime(FormatStyle.MEDIUM)
                : DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM);
    }

    private static TemporalAccessor temporal(Arg.Moment moment) {
        return moment.value() instanceof Instant instant
                ? ZonedDateTime.ofInstant(instant, ZoneId.systemDefault()) : moment.value();
    }

    private @Nullable Catalogue.Match lookup(Catalogue catalogue, String path, Locale locale) {
        Catalogue.Match match = catalogue.match(path, locale);
        if (match == null) {
            match = catalogue.match(path, resolver.fallback());
        }
        return match == null ? catalogue.match(path, catalogue.sourceLocale()) : match;
    }

    private record BadFormat(MessageKey key, Locale locale, String argument) { }
    private record BadText(String raw, String argument) { }
}
