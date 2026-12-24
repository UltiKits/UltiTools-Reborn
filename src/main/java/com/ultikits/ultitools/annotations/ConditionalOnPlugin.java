package com.ultikits.ultitools.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Uses a class only when other server plugins are installed.
 * <p>
 * Put it on a component that refers to another plugin's types. If a named plugin is not installed,
 * the framework's scans skip the class <b>without loading it</b>, so its superclass, fields and
 * method signatures may use types that do not exist on that server. One {@code INFO} line per
 * module or external plugin lists the skipped components and the missing plugins.
 *
 * <pre>{@code
 * public interface PriceFormatter {
 *     String format(double amount);
 * }
 *
 * @Service
 * @ConditionalOnPlugin("Vault")
 * public class VaultPriceFormatter implements PriceFormatter {
 *     private final Economy economy = ...; // a Vault type
 * }
 *
 * @Service
 * public class ShopService {
 *     @Autowired(required = false)
 *     private PriceFormatter formatter; // null without Vault
 * }
 * }</pre>
 *
 * <p>Inject such a component through a type of your own, as above. A field declared as the
 * conditional class itself makes the JVM load that class, which fails if its superclass is missing.
 *
 * <p><b>Installed, not enabled.</b> The condition checks that
 * {@link org.bukkit.plugin.PluginManager#getPlugin(String)} finds the plugin. It does not check that
 * the plugin is enabled. Vault and PlaceholderAPI enable before UltiTools. Another plugin can enable
 * after the modules load, so a module must not call its API before it is enabled. An external plugin
 * controls this order with its own {@code depend} or {@code softdepend}.
 *
 * <p><b>Declare the plugin too.</b> List it under {@code softdepend} in your {@code plugin.yml}. This
 * annotation does not make another plugin's classes visible.
 *
 * <p><b>What it covers.</b> The condition applies to components, {@code @Configuration} classes,
 * {@code @ConfigEntity} classes, configuration converters and {@code @Table} entities found by a scan
 * of a module or a connected external plugin. It also applies to classes nested in the annotated class
 * and to its subclasses. A subclass or nested class with its own annotation needs the plugins of both.
 * It has no effect on classes that you register or create yourself, on the main class, or when
 * it is placed on another annotation. To refuse the whole module without a plugin, use {@code depend}
 * in its {@code plugin.yml}. For a dependency on another module, use {@link PluginDependency}.
 *
 * <p>The framework decides once, when it loads the module or connects the external plugin. With
 * {@link ConditionalOnConfig} on the same class, both conditions must hold.
 *
 * @since 7.10.0
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface ConditionalOnPlugin {
    /**
     * The names of the required server plugins, as in their {@code plugin.yml}. All of them must be
     * installed.
     *
     * @return the required plugin names
     */
    String[] value();
}
