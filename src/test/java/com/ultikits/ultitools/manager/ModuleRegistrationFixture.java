package com.ultikits.ultitools.manager;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.interfaces.DataStore;
import java.io.File;
import java.util.function.Consumer;

final class ModuleRegistrationFixture {
    private ModuleRegistrationFixture() { /* Test helpers only. */ }

    static void framework(UltiTools framework, File folder) {
        var dependencies = mock(DependenceManagers.class);
        when(dependencies.getContext()).thenReturn(new SimpleContainer());
        when(framework.getDependenceManagers()).thenReturn(dependencies);
        when(framework.getDataFolder()).thenReturn(folder);
        when(framework.getDataStore()).thenReturn(mock(DataStore.class, CALLS_REAL_METHODS));
        when(framework.getCommandManager()).thenReturn(mock(CommandManager.class));
        when(framework.getListenerManager()).thenReturn(mock(ListenerManager.class));
    }

    static void configureContainer(UltiToolsPlugin module, Consumer<SimpleContainer> configure) {
        when(module.getContext()).thenCallRealMethod();
        doAnswer(call -> {
            call.callRealMethod();
            configure.accept(call.getArgument(0));
            return null;
        }).when(module).setContext(any(SimpleContainer.class));
    }

    static boolean register(PluginManager manager, UltiToolsPlugin module) {
        try (var core = mockStatic(UltiTools.class, CALLS_REAL_METHODS)) {
            core.when(UltiTools::getPluginVersion).thenReturn(Integer.MAX_VALUE);
            return manager.register(module);
        }
    }
}
