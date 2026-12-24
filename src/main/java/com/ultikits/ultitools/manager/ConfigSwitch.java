package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.manager.ManagerKeys.CONFIG_BINDING_SWITCH_KEPT;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.annotations.EnabledBy;
import com.ultikits.ultitools.aop.ProxyFactory;
import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.context.MergedAnnotationResolver;
import com.ultikits.ultitools.text.Arg;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.Nullable;

/**
 * One on/off setting named by {@code @EnabledBy} or {@code @Scheduled(enabledKey = ...)}. It keeps the
 * state read at load or at the last applied reload, so every consumer changes at the reload step and
 * not whenever the config field does. Held by its consumer (the executor, the listener's registration
 * or the bound task) and gone with it.
 */
final class ConfigSwitch implements BooleanSupplier {
    private final String target;
    private final ConfigBindings.Source source;
    private volatile boolean on;

    private ConfigSwitch(String target, ConfigBindings.Source source) {
        this.target = target;
        this.source = source;
        this.on = source.readBoolean();
    }

    static ConfigSwitch resolve(ConfigOwner owner, String target, Class<? extends AbstractConfigEntity> config, String key) {
        return new ConfigSwitch(target, ConfigBindings.resolveSwitch(owner, target, config, key));
    }

    /** @return the resolved {@code @EnabledBy} of a bean's class, or {@code null} without one */
    static @Nullable ConfigSwitch of(ConfigOwner owner, Object bean) {
        EnabledBy enabledBy = declaredOn(bean);
        return enabledBy == null ? null
                : resolve(owner, ProxyFactory.unwrap(bean.getClass()).getSimpleName(), enabledBy.config(), enabledBy.key());
    }

    static @Nullable EnabledBy declaredOn(Object bean) {
        return MergedAnnotationResolver.find(ProxyFactory.unwrap(bean.getClass()), EnabledBy.class);
    }

    @Override
    public boolean getAsBoolean() {
        return on;
    }

    String key() {
        return source.key;
    }

    /**
     * Applies the reloaded value, or keeps the running state when the entity's reload was not validated.
     *
     * @return whether the state changed
     */
    boolean refresh(ConfigOwner owner, ReloadReport report) {
        if (source.lastReloadFailed()) {
            String reason = ConfigBindings.reloadReason(CONFIG_BINDING_SWITCH_KEPT,
                    Arg.string("target", target), Arg.string("config", source.configName()),
                    Arg.string("config_key", source.key),
                    Arg.string("file", String.valueOf(source.entity.getConfigFilePath())),
                    Arg.string("state", String.valueOf(on)));
            Bukkit.getLogger().log(Level.WARNING, "[UltiTools-API] " + owner.name() + ": " + reason);
            report.partial(reason);
            return false;
        }
        boolean next = source.readBoolean();
        if (next == on) {
            return false;
        }
        on = next;
        Bukkit.getLogger().log(Level.INFO, String.format("[UltiTools-API] %s: %s is now %s (%s key '%s')",
                owner.name(), target, next ? "on" : "off", source.configName(), source.key));
        return true;
    }
}
