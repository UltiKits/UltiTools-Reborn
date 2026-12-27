package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.manager.ManagerKeys.*;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.FrameworkMessages;

import java.lang.reflect.Field;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Stream;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.annotations.command.CmdCD;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.scheduling.internal.DurationText;
import com.ultikits.ultitools.utils.ReflectionUtil;

/**
 * Resolution rules for a {@link Scheduled} period/delay or a {@link CmdCD} cooldown bound to a
 * module config key (#531). One place for the shape rules, the key lookup and the value range, so
 * the load-time check, the scheduler and the reload step cannot disagree about what a binding is.
 * <p>
 * A bound timing is a whole number of <b>seconds</b>, or of the annotation's {@code unit}, or a {@link Duration} of whole
 * seconds, which has its own unit, read from the {@code @ConfigEntry}
 * field of the module's own registered config entity -- the same instance {@code /ul reload}
 * reloads in place, resolved once at load and kept, so there is one source of truth. A reload
 * that {@code validateFields()} refused never reaches the binding step, and neither does one that
 * failed with an {@code IOException} or an unreadable or unparseable file: as of #589
 * {@code ConfigManager.reloadConfigs} lets every such failure through instead of logging and
 * continuing past it (#533), so the binding step only ever sees a validated reload. The binding's
 * own range rule is still checked as well. The default lives only in that
 * field's initializer; an annotation literal next to a binding is refused rather than used as a
 * fallback, because after {@code init()} a declared key always has a value and a fallback would be
 * a second, hand-synchronised copy of the default.
 * <p>
 * Ranges: a bound {@code @Scheduled} period or delay must be 1 to {@link #MAX_TICK_SECONDS}
 * seconds -- {@code 0} does not mean "off" and does not mean "run once". A bound {@code @CmdCD}
 * cooldown may be 0 to {@link Integer#MAX_VALUE} seconds, where {@code 0} means "no cooldown"
 * (maintainer ruling, 2026-09-23). Out of range is refused at load; on reload the running value is
 * kept.
 *
 * <p>UltiTools 6.3.0 introduced the binding minimum of {@value #MIN_API_VERSION}. On 7.x,
 * modules must declare at least {@code api-version: 700} in {@code plugin.yml}, up to the
 * running framework's API level. External plugins do not declare a module API level.
 */
final class ConfigBindings {

    /** Bukkit's nominal tick rate. A bound seconds value is multiplied by this. */
    static final long TICKS_PER_SECOND = 20L;

    /**
     * Largest bound period or delay, in seconds: the tick count then fits in an {@code int}, so the
     * reschedule arithmetic ({@code int} tick plus period, in {@code long}) cannot overflow. That is
     * about 3.4 years (#531 gate-1 IN-03).
     */
    static final long MAX_TICK_SECONDS = Integer.MAX_VALUE / TICKS_PER_SECOND;

    /** The same ceiling in ticks: every interval of a bound task, bound or literal, is at most this. */
    static final long MAX_TICKS = MAX_TICK_SECONDS * TICKS_PER_SECOND;

    /**
     * The minimum for bindings alone. {@link ModuleApiLevels} sets the higher 7.x floor. An
     * older framework silently drops the binding elements, so this floor is what makes it refuse the
     * module instead (#531 gate-1 WR-03).
     */
    static final int MIN_API_VERSION = 630;

    /**
     * The minimum for {@code @EnabledBy}, {@code enabledKey} and {@code unit}. Earlier frameworks ignore
     * them, which would leave a feature on that its operator turned off, or run a task 60 times too often.
     */
    static final int MIN_SWITCH_API_VERSION = 71000;

    /** Fixed load-time rule; reload reports use the corresponding catalogue key. */
    static final String TIMER_RULE = "a bound @Scheduled period or delay must be a whole number of seconds "
            + "from 1 to " + MAX_TICK_SECONDS + " (0 does not mean off)";

    /** The units {@code @Scheduled(unit = ...)} accepts; none is shorter than the one-second minimum. */
    private static final Set<TimeUnit> TIMER_UNITS =
            Collections.unmodifiableSet(EnumSet.of(TimeUnit.SECONDS, TimeUnit.MINUTES, TimeUnit.HOURS, TimeUnit.DAYS));

    /** Fixed load-time cooldown rule. */
    static final String COOLDOWN_RULE = "a bound @CmdCD cooldown must be a whole number of seconds "
            + "from 0 (no cooldown) to " + Integer.MAX_VALUE;

    /** The field types a binding may read. */
    private static final Set<Class<?>> TIMING_FIELD_TYPES = Collections.unmodifiableSet(
            new HashSet<>(Arrays.<Class<?>>asList(int.class, long.class, Integer.class, Long.class, Duration.class)));

    private ConfigBindings() {
        // Static rules only.
    }

    /**
     * Renders a reload-report reason in the server fallback language.
     * @param key the framework reason key
     * @param args named message arguments
     * @return plain text for the reload report
     */
    static String reloadReason(MessageKey key, Arg... args) {
        return FrameworkMessages.plain(key, args);
    }

    /**
     * @param scheduled the annotation
     * @return {@code true} if any binding element is set, including {@code unit}, which means nothing
     *         without a bound timing and is refused by {@link #checkShape(String, Scheduled)} alone
     */
    static boolean isBound(Scheduled scheduled) {
        return scheduled.config() != AbstractConfigEntity.class
                || !scheduled.periodKey().isEmpty()
                || !scheduled.delayKey().isEmpty()
                || needsSwitchApi(scheduled);
    }

    /**
     * @param scheduled the annotation
     * @return {@code true} if it uses an element that frameworks before 7.10.0 ignore
     */
    static boolean needsSwitchApi(Scheduled scheduled) {
        return !scheduled.enabledKey().isEmpty() || scheduled.unit() != TimeUnit.SECONDS;
    }

    /**
     * @param cmdCD the annotation
     * @return {@code true} if either binding element is set
     */
    static boolean isBound(CmdCD cmdCD) {
        return cmdCD.config() != AbstractConfigEntity.class || !cmdCD.key().isEmpty();
    }

    /**
     * Refuses a {@link Scheduled} binding whose elements contradict each other: a key without a
     * config class, a config class without any key, or a literal set alongside the key that
     * replaces it. Async bindings use a synchronous trigger to observe each fire before dispatching
     * the body, so they obey the same shape rules as sync bindings (#535).
     *
     * @param owner     {@code Class.method}, for the message
     * @param scheduled the bound annotation
     * @throws PluginModuleException naming the owner and the contradicting elements
     */
    static void checkShape(String owner, Scheduled scheduled) {
        checkUnit(owner, scheduled);
        checkNamesABinding(owner, scheduled);
        checkNoLiteralBesideItsKey(owner, scheduled);
        checkLiteralHalfWithinCeiling(owner, scheduled);
    }

    /** A unit no bound timing uses, or one too short for a bound timing. */
    private static void checkUnit(String owner, Scheduled scheduled) {
        if (!TIMER_UNITS.contains(scheduled.unit())) {
            throw shapeError(owner, "@Scheduled sets unit = " + scheduled.unit()
                    + "; a bound period or delay can be in SECONDS, MINUTES, HOURS or DAYS");
        }
        if (scheduled.unit() != TimeUnit.SECONDS && scheduled.periodKey().isEmpty() && scheduled.delayKey().isEmpty()) {
            throw shapeError(owner, "@Scheduled sets unit = " + scheduled.unit() + " but neither periodKey nor delayKey; "
                    + "unit applies only to bound values, and a literal period or delay is always in ticks");
        }
    }

    /**
     * A unit that would change nothing, because every bound timing is a {@link Duration}.
     *
     * @param owner     {@code Class.method}, for the message
     * @param scheduled the bound annotation
     * @param bound     its resolved timings, {@code null} for one that is a literal
     */
    static void checkUnitIsUsed(String owner, Scheduled scheduled, Source... bound) {
        if (scheduled.unit() != TimeUnit.SECONDS && Stream.of(bound).allMatch(source -> source == null || source.isDuration())) {
            throw shapeError(owner, "@Scheduled sets unit = " + scheduled.unit()
                    + " but binds only Duration settings, which have their own unit; remove unit");
        }
    }

    /** A key without a config class, or a config class without a key. */
    private static void checkNamesABinding(String owner, Scheduled scheduled) {
        if (scheduled.config() == AbstractConfigEntity.class) {
            throw shapeError(owner, "@Scheduled names periodKey, delayKey or enabledKey but no config class; "
                    + "set config = <YourConfig>.class");
        }
        if (scheduled.periodKey().isEmpty() && scheduled.delayKey().isEmpty() && scheduled.enabledKey().isEmpty()) {
            throw shapeError(owner, "@Scheduled names config class " + scheduled.config().getSimpleName()
                    + " but none of periodKey, delayKey and enabledKey");
        }
    }

    /** A literal set alongside the key that replaces it: the default lives only in the config field. */
    private static void checkNoLiteralBesideItsKey(String owner, Scheduled scheduled) {
        if (!scheduled.periodKey().isEmpty() && scheduled.period() != -1) {
            throw shapeError(owner, "@Scheduled sets both period=" + scheduled.period() + " and periodKey '"
                    + scheduled.periodKey() + "'; the default lives only in the config field, so leave period unset");
        }
        if (!scheduled.delayKey().isEmpty() && scheduled.delay() != 0) {
            throw shapeError(owner, "@Scheduled sets both delay=" + scheduled.delay() + " and delayKey '"
                    + scheduled.delayKey() + "'; the default lives only in the config field, so leave delay unset");
        }
    }

    /**
     * The literal half of a partially bound task is held to the same tick ceiling as the bound
     * half, so every interval of a bound task fits in Bukkit's int tick window and the reschedule
     * arithmetic stays exact across its wraparound (Codex round 10 on #536).
     */
    private static void checkLiteralHalfWithinCeiling(String owner, Scheduled scheduled) {
        if (scheduled.delayKey().isEmpty() && (scheduled.delay() < 0 || scheduled.delay() > MAX_TICKS)) {
            throw shapeError(owner, "@Scheduled binds " + (scheduled.periodKey().isEmpty()
                    ? "enabledKey '" + scheduled.enabledKey() : "periodKey '" + scheduled.periodKey()) + "' with a literal delay="
                    + scheduled.delay() + " ticks; next to a binding a literal delay must be 0 to " + MAX_TICKS + " ticks");
        }
        if (scheduled.periodKey().isEmpty() && scheduled.period() > MAX_TICKS) {
            throw shapeError(owner, "@Scheduled binds " + (scheduled.delayKey().isEmpty()
                    ? "enabledKey '" + scheduled.enabledKey() : "delayKey '" + scheduled.delayKey()) + "' with a literal period="
                    + scheduled.period() + " ticks; next to a binding a literal period must be at most " + MAX_TICKS
                    + " ticks (or -1 to run once)");
        }
    }

    /**
     * Refuses a {@link CmdCD} binding whose elements contradict each other.
     *
     * @param owner the executor class, or {@code Class.method}, for the message
     * @param cmdCD the bound annotation
     * @throws PluginModuleException naming the owner and the contradicting elements
     */
    static void checkShape(String owner, CmdCD cmdCD) {
        if (cmdCD.config() == AbstractConfigEntity.class) {
            throw shapeError(owner, "@CmdCD names key '" + cmdCD.key() + "' but no config class; "
                    + "set config = <YourConfig>.class");
        }
        if (cmdCD.key().isEmpty()) {
            throw shapeError(owner, "@CmdCD names config class " + cmdCD.config().getSimpleName() + " but no key");
        }
        if (cmdCD.value() != 0) {
            throw shapeError(owner, "@CmdCD sets both value=" + cmdCD.value() + " and key '" + cmdCD.key()
                    + "'; the default lives only in the config field, so leave value unset");
        }
    }

    /**
     * A resolved binding: the module's config entity and the {@code @ConfigEntry} field a key
     * names. The entity is reloaded in place, so reading the field again after a reload sees the
     * reloaded value.
     */
    static final class Source {
        final AbstractConfigEntity entity;
        final Field field;
        final String key;

        Source(AbstractConfigEntity entity, Field field, String key) {
            this.entity = entity;
            this.field = field;
            this.key = key;
        }

        /**
         * @return the current field value in seconds, or in the annotation's unit for an integral field
         *         ({@link #unit}); {@code null} for a {@code null} field or a length that is not whole seconds
         */
        Long readSeconds() {
            return DurationText.boundNumber(ReflectionUtil.getFieldValue(entity, field));
        }

        /** @return the current field value as messages show it */
        String describeValue() {
            return DurationText.describe(ReflectionUtil.getFieldValue(entity, field));
        }

        boolean isDuration() {
            return field.getType() == Duration.class;
        }

        /** @return the unit of {@link #readSeconds}: {@code declared}, or seconds for a {@link Duration} */
        TimeUnit unit(TimeUnit declared) {
            return isDuration() ? TimeUnit.SECONDS : declared;
        }

        /** @return the current value of a field accepted by {@link ConfigBindings#resolveSwitch} */
        boolean readBoolean() {
            return (Boolean) ReflectionUtil.getFieldValue(entity, field);
        }

        /**
         * Makes a panel write that sets this key outside {@code rule}'s range fail, in the shape of a
         * {@code @Range} violation. Called once the
         * value has passed the same range check at load.
         *
         * @param rule    {@link ConfigBindings#TIMER_RULE} or {@link ConfigBindings#COOLDOWN_RULE}
         * @param isValid the matching range check
         */
        void enforceOnPanelWrites(String rule, Predicate<Long> isValid) {
            entity.addBindingRange(key, rule, isValid);
        }

        /** @return the entity's simple class name, for messages */
        String configName() {
            return entity.getClass().getSimpleName();
        }

        /**
         * Whether this entity's last load or reload did not complete its validation -- for example a
         * write-back {@code IOException} that {@link ConfigManager} caught (Codex round 1 on #536). Its
         * fields may then hold values their validation never checked, so the reload step keeps the
         * running value.
         *
         * @return {@code true} if the value must not be applied
         */
        boolean lastReloadFailed() {
            return entity.isLastInitIncomplete();
        }

        /**
         * A value source for the {@code @CmdCD} reload step: reads the field, or throws
         * {@link ReloadFailedException} when {@link #lastReloadFailed()}.
         *
         * @return the source
         */
        ReloadSource reloadSource() {
            return new ReloadSource(this);
        }
    }

    /** What {@link Source#reloadSource()} returns: the seconds of the binding, and the binding for messages. */
    record ReloadSource(Source binding) implements Supplier<Long> {
        @Override
        public Long get() {
            if (binding.lastReloadFailed()) {
                throw new ReloadFailedException(binding.entity.getConfigFilePath());
            }
            return binding.readSeconds();
        }
    }

    /**
     * Thrown by {@link Source#reloadSource()} when the bound entity's last reload failed, so the
     * {@code @CmdCD} reload step can keep the running value and say why.
     */
    static final class ReloadFailedException extends IllegalStateException {
        private static final long serialVersionUID = 1L;

        private final String configFilePath;

        ReloadFailedException(String configFilePath) {
            super("the reload of " + configFilePath + " did not complete (for example, its write-back "
                    + "threw an IOException), so its values were not validated");
            this.configFilePath = configFilePath;
        }

        /** Localizes this framework-owned source reason without translating arbitrary exception messages. */
        String reportReason() {
            return reloadReason(CONFIG_BINDING_RELOAD_INCOMPLETE, Arg.string("file", String.valueOf(configFilePath)));
        }
    }

    /**
     * Resolves {@code key} on the single config entity of {@code configClass} registered for
     * {@code configOwner}.
     *
     * @param configOwner the host owning the config
     * @param owner       {@code Class.method} or the executor class, for the message
     * @param configClass the bound config class
     * @param key         the {@code @ConfigEntry} path
     * @return the resolved source
     * @throws PluginModuleException when the class is not registered exactly once, the key names
     *                               no {@code @ConfigEntry} field, or the field is neither integral nor a Duration
     * @throws ConfigurationException when the entity's load failed with an {@code IOException} that
     *                                {@code ConfigManager} caught, so its values were never validated
     */
    static Source resolve(ConfigOwner configOwner, String owner,
                          Class<? extends AbstractConfigEntity> configClass, String key) {
        return resolve(configOwner, owner, configClass, key, TIMING_FIELD_TYPES,
                "a bound value must be an int, long, Integer or Long number, or a Duration");
    }

    /**
     * Resolves an on/off setting like {@link #resolve(ConfigOwner, String, Class, String)}. Only a
     * primitive field is accepted, so the setting always has a value.
     */
    static Source resolveSwitch(ConfigOwner configOwner, String owner,
                                Class<? extends AbstractConfigEntity> configClass, String key) {
        return resolve(configOwner, owner, configClass, key, Collections.singleton(boolean.class),
                "an on/off setting must be a primitive boolean");
    }

    private static Source resolve(ConfigOwner configOwner, String owner, Class<? extends AbstractConfigEntity> configClass,
            String key, Set<Class<?>> fieldTypes, String typeRule) {
        ConfigManager manager = UltiTools.getInstance().getConfigManager();
        List<? extends AbstractConfigEntity> entities = configOwner.key() instanceof UltiToolsPlugin module
                ? manager.getConfigEntities(module, configClass) : manager.getConfigEntitiesForOwner(configOwner, configClass);
        return resolve(configOwner, owner, configClass, key, entities, fieldTypes, typeRule);
    }

    private static Source resolve(ConfigOwner configOwner, String owner, Class<? extends AbstractConfigEntity> configClass,
            String key, List<? extends AbstractConfigEntity> entities, Set<Class<?>> fieldTypes, String typeRule) {
        String ownerDescription = configOwner.kindLabel() + " '" + configOwner.name() + "'";
        if (entities == null || entities.isEmpty()) {
            throw shapeError(owner, "binds key '" + key + "' of " + configClass.getSimpleName()
                    + ", which is not registered for " + ownerDescription);
        }
        if (entities.size() > 1) {
            throw shapeError(owner, "binds key '" + key + "' of " + configClass.getSimpleName()
                    + ", which is registered " + entities.size() + " times for " + ownerDescription
                    + " (a directory @ConfigEntity?); a binding needs exactly one instance");
        }
        AbstractConfigEntity entity = entities.get(0);
        if (entity.isLastInitIncomplete()) {
            throw new ConfigurationException(ErrorCode.CONFIG_LOAD_FAILED, String.format(
                    "%s refused to load: %s binds key '%s' of %s, but loading %s did not complete "
                            + "(for example, its write-back threw an IOException), so its values were not validated. "
                            + "Fix the cause logged above (such as the file's permissions) and restart.", configOwner.diagnosticLabel(), owner, key, configClass.getSimpleName(),
                    entity.getConfigFilePath()));
        }
        Field field = findEntryField(entity.getClass(), key);
        if (field == null) {
            throw shapeError(owner, "binds key '" + key + "', which matches no @ConfigEntry path on "
                    + configClass.getSimpleName());
        }
        if (!fieldTypes.contains(field.getType())) {
            throw shapeError(owner, "binds key '" + key + "' of " + configClass.getSimpleName()
                    + ", whose field '" + field.getName() + "' is " + field.getType().getSimpleName()
                    + "; " + typeRule);
        }
        return new Source(entity, field, key);
    }


    /**
     * @return the {@code @ConfigEntry} field of {@code entityClass} (declared or inherited) whose
     *         path -- or field name, when the path is empty -- equals {@code key}, or {@code null}
     */
    private static Field findEntryField(Class<?> entityClass, String key) {
        for (Field field : ReflectionUtil.getFields(entityClass)) {
            ConfigEntry entry = ReflectionUtil.getAnnotation(field, ConfigEntry.class);
            if (entry != null && key.equals(entry.path().isEmpty() ? field.getName() : entry.path())) {
                return field;
            }
        }
        return null;
    }

    /** @return the largest bound period or delay in {@code unit}, {@link #MAX_TICK_SECONDS} for seconds */
    static long maxTimerValue(TimeUnit unit) {
        return unit.convert(MAX_TICK_SECONDS, TimeUnit.SECONDS);
    }

    /**
     * @param value a bound value in {@code unit}
     * @param unit  the annotation's unit
     * @return {@code true} for a scheduling value in [1, {@link #maxTimerValue(TimeUnit)}]
     */
    static boolean isValidTimerValue(Long value, TimeUnit unit) {
        return value != null && value >= 1 && value <= maxTimerValue(unit);
    }

    /** @return the fixed load-time rule for a bound period or delay in {@code unit} */
    static String timerRule(TimeUnit unit) {
        return unit == TimeUnit.SECONDS ? TIMER_RULE : "a bound @Scheduled period or delay with unit = " + unit
                + " must be a whole number from 1 to " + maxTimerValue(unit) + " (0 does not mean off)";
    }

    /** @return {@link #timerRule(TimeUnit)} for reload reports, from the message catalogue */
    static Text timerRuleText(TimeUnit unit) {
        Arg max = Arg.number("max", maxTimerValue(unit));
        return unit == TimeUnit.SECONDS ? Text.of(CONFIG_BINDING_TIMER_RULE, max)
                : Text.of(CONFIG_BINDING_TIMER_RULE_UNIT, Arg.string("unit", unit.name()), max);
    }

    /**
     * @param seconds a bound value
     * @return {@code true} for a cooldown value in [0, {@link Integer#MAX_VALUE}]; 0 means no cooldown
     */
    static boolean isValidCooldownSeconds(Long seconds) {
        return seconds != null && seconds >= 0 && seconds <= Integer.MAX_VALUE;
    }

    /**
     * Refuses a module that uses a binding while declaring an {@code api-version} below
     * {@link #MIN_API_VERSION}.
     *
     * @param plugin       the module
     * @param firstBinding the first bound declaration found, for the message
     * @throws PluginModuleException if the declared floor is too low
     */
    static void checkApiVersionFloor(UltiToolsPlugin plugin, String firstBinding) {
        int declared = plugin.getMinUltiToolsVersion();
        if (declared < MIN_API_VERSION) {
            throw new PluginModuleException(ErrorCode.CONFIG_ERROR, String.format(
                    "Module '%s' uses a config binding (%s) but declares api-version: %d in plugin.yml; a module "
                            + "using a config-bound @Scheduled or @CmdCD must declare api-version: %d or higher, "
                            + "because an older framework silently ignores the binding and runs the wrong timing",
                    plugin.getPluginName(), firstBinding, declared, MIN_API_VERSION));
        }
    }

    /**
     * Refuses a module that uses {@code @EnabledBy}, {@code enabledKey} or {@code unit} while admitting
     * frameworks that ignore them.
     *
     * @param plugin   the module
     * @param firstUse the first such declaration found, for the message
     * @throws PluginModuleException if the declared floor is too low
     */
    static void checkSwitchApiVersionFloor(UltiToolsPlugin plugin, String firstUse) {
        int declared = plugin.getMinUltiToolsVersion();
        if (declared < MIN_SWITCH_API_VERSION) {
            throw new PluginModuleException(ErrorCode.CONFIG_ERROR, String.format(
                    "Module '%s' uses @EnabledBy or @Scheduled enabledKey/unit (%s) but declares api-version: %d in "
                            + "plugin.yml; it must declare api-version: %d or higher, because an older framework "
                            + "silently ignores them and runs what the setting turned off",
                    plugin.getPluginName(), firstUse, declared, MIN_SWITCH_API_VERSION));
        }
    }

    /**
     * The load-time refusal for an out-of-range bound value uses the same exception type as a
     * {@code @Range} violation and never rewrites the rejected value.
     *
     * @param configOwner the host refusing to load
     * @param owner  {@code Class.method} or the executor class
     * @param source the binding, which still holds the refused value
     * @param rule   the rule it broke
     * @return the exception to throw
     */
    static ConfigurationException invalidValueAtLoad(ConfigOwner configOwner, String owner, Source source,
                                                     String rule) {
        String recovery = configOwner.key() instanceof UltiToolsPlugin
                ? "The file was not modified - fix the value and restart."
                : "The bound value was not changed - fix the value and connect again.";
        return new ConfigurationException(ErrorCode.CONFIG_VALIDATION_FAILED, String.format(
                "%s refused to load: %s is bound to %s key '%s' (%s), which has value %s; %s. %s",
                configOwner.diagnosticLabel(), owner, source.configName(), source.key,
                source.entity.getConfigFilePath(), source.describeValue(), rule, recovery));
    }

    private static PluginModuleException shapeError(String owner, String detail) {
        return new PluginModuleException(ErrorCode.CONFIG_ERROR,
                "Invalid config binding on " + owner + ": " + detail);
    }
}
