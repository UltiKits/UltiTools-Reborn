package com.ultikits.testfixtures.duplicatebean.module;

import com.ultikits.testfixtures.duplicatebean.DuplicateProduct;
import com.ultikits.testfixtures.externalunwind.UnwindOwnedEntity;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Bean;
import com.ultikits.ultitools.annotations.Configuration;
import com.ultikits.ultitools.annotations.EnableAutoRegister;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** A module whose configuration class declares two factories with one bean name. */
@UltiToolsModule(additionalEntities = UnwindOwnedEntity.class)
@EnableAutoRegister
public class DuplicateBeanModule extends UltiToolsPlugin {
    public final List<String> events = new ArrayList<>();
    public Runnable onAssembly = () -> {};

    public DuplicateBeanModule(Path folder) {
        super("DuplicateBeanModule", "1.0.0", List.of(), List.of(), 0,
                DuplicateBeanModule.class.getName(), folder.toString());
    }

    @Override
    public boolean registerSelf() {
        events.add("activated");
        return true;
    }

    @Configuration
    public static class Config {
        @Autowired private UltiToolsPlugin owner;

        @Bean("shared")
        public DuplicateProduct first() {
            return product();
        }

        @Bean("shared")
        public DuplicateProduct second() {
            return product();
        }

        private DuplicateProduct product() {
            var module = (DuplicateBeanModule) owner;
            return new DuplicateProduct(module.events, module.onAssembly);
        }
    }
}
