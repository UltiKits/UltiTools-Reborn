package com.ultikits.testfixtures.hostassembly.external;

import com.ultikits.ultitools.annotations.Bean;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Configuration;
import org.bukkit.plugin.java.JavaPlugin;

public class AssemblyPlugin extends JavaPlugin {
    public Runnable configure = () -> {};
    public Object product = new Object();

    @Configuration
    public static class Config {
        @Autowired private AssemblyPlugin owner;

        @Bean
        public Object assemblyProduct() {
            owner.configure.run();
            return owner.product;
        }
    }
}
