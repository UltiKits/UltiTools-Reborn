package com.ultikits.testfixtures.hostassembly.module;

import com.ultikits.testfixtures.externalunwind.UnwindOwnedEntity;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Bean;
import com.ultikits.ultitools.annotations.Configuration;
import com.ultikits.ultitools.annotations.EnableAutoRegister;
import com.ultikits.ultitools.annotations.PostConstruct;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import java.nio.file.Path;
import java.util.List;

@UltiToolsModule(additionalEntities = UnwindOwnedEntity.class)
@EnableAutoRegister
public class AssemblyModule extends UltiToolsPlugin {
    public Runnable activate = () -> {};
    public Runnable configure = () -> {};
    public Runnable beforeConfigure = () -> {};
    public Object product = new Object();

    public AssemblyModule(Path folder) {
        super("AssemblyModule", "1.0.0", List.of(), List.of(), 0,
                AssemblyModule.class.getName(), folder.toString());
    }

    @Override
    public boolean registerSelf() {
        activate.run();
        return true;
    }

    @Configuration
    public static class Config {
        @Autowired private UltiToolsPlugin owner;

        @PostConstruct
        public void beforeConfigure() {
            ((AssemblyModule) owner).beforeConfigure.run();
        }

        @Bean
        public Object assemblyProduct() {
            AssemblyModule module = (AssemblyModule) owner;
            module.configure.run();
            return module.product;
        }
    }
}
