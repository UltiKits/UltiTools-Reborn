package com.ultikits.testfixtures.reloadhooks;

import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.OnReload;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** A module whose main class carries hook annotations, which only its beans may use. */
@UltiToolsModule
public class MainHookModule extends UltiToolsPlugin {
    public final List<String> calls = new ArrayList<>();

    public MainHookModule(Path folder) {
        super("MainHookModule", "1.0.0", List.of(), List.of(), 0, MainHookModule.class.getName(), folder.toString());
    }

    @Override
    public boolean registerSelf() {
        return true;
    }

    @OnReload
    void misplaced() {
        calls.add("misplaced");
    }

    @OnReload
    static void unsupported(String argument) {
        throw new AssertionError(argument);
    }

    @Override
    @OnReload
    protected void onReload(ReloadReport report) {
        calls.add("main");
    }

    @Service
    public static class HookBean {
        private final UltiToolsPlugin module;

        public HookBean(UltiToolsPlugin module) {
            this.module = module;
        }

        @OnReload
        void restart() {
            ((MainHookModule) module).calls.add("bean");
        }
    }
}
