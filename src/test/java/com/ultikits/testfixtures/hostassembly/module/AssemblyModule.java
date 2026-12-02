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
    private static AssemblyModule instance;
    public Runnable activate = () -> {};
    public Runnable deactivate = () -> {};
    public Runnable configure = () -> {};
    public Runnable beforeConfigure = () -> {};
    public Object product = new Object();

    public AssemblyModule(Path folder) {
        this(folder, "1.0.0");
    }

    public AssemblyModule(Path folder, String version) {
        this(folder, version, "AssemblyModule");
    }

    private AssemblyModule(Path folder, String version, String name) {
        super(name, version, List.of(), List.of(), 0,
                AssemblyModule.class.getName(), folder.toString());
    }

    public static final class SecondModule extends AssemblyModule {
        public SecondModule(Path folder) {
            super(folder, "1.0.0", "SecondModule");
        }
    }

    public static AssemblyModule current() {
        return instance;
    }

    @Override
    public boolean registerSelf() {
        activate.run();
        return true;
    }

    @Override
    protected void onUnregister() {
        deactivate.run();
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
