package com.ultikits.ultitools.interfaces;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;

/**
 * Listener interface for configuration changes.
 * Implementations can react to configuration reloads.
 *
 * <pre>{@code
 * @Service
 * public class MyService {
 *     @Autowired
 *     private MyConfig config;
 *     
 *     @PostConstruct
 *     public void init() {
 *         config.addChangeListener(cfg -> {
 *             // Handle config reload
 *             refreshCache();
 *         });
 *     }
 * }
 * }</pre>
 * <p>
 * Register a listener once, not in a method that runs on every reload: the configuration keeps each registration
 * until it is removed. As of 7.10.0 a bean method marked
 * {@link com.ultikits.ultitools.annotations.OnConfigChange} does the same without a registration.
 *
 * @author wisdomme
 * @since 6.2.0
 */
@FunctionalInterface
public interface ConfigChangeListener {
    
    /**
     * Called when the configuration is reloaded.
     *
     * @param config the reloaded configuration object
     */
    void onConfigReload(AbstractConfigEntity config);
}
