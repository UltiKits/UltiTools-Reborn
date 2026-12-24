package com.ultikits.testfixtures.duplicatebean.external;

import com.ultikits.testfixtures.duplicatebean.DuplicateProduct;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Bean;
import com.ultikits.ultitools.annotations.Configuration;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.plugin.java.JavaPlugin;

/** An external plugin whose configuration class declares two factories with one bean name. */
public class DuplicateBeanPlugin extends JavaPlugin {
    public final List<String> events = new ArrayList<>();
    public Runnable onAssembly = () -> {};

    @Configuration
    public static class Config {
        @Autowired private DuplicateBeanPlugin owner;

        @Bean("shared")
        public DuplicateProduct first() {
            return new DuplicateProduct(owner.events, owner.onAssembly);
        }

        @Bean("shared")
        public DuplicateProduct second() {
            return new DuplicateProduct(owner.events, owner.onAssembly);
        }
    }
}
