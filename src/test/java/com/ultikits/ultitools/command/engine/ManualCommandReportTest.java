package com.ultikits.ultitools.command.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.command.BrigadierCommand;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.manager.CommandManager;
import io.papermc.paper.command.brigadier.CommandSourceStack;

/** Scans real containers through the manager and fires the captured Paper commands event. */
class ManualCommandReportTest {
    private static final String REPORT = "manualRegister = true";
    private final List<String> messages = new ArrayList<>();
    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<UltiTools> ulti;
    private CommandTestSupport.Lifecycle lifecycle;
    private CommandManager manager;
    private UltiToolsPlugin module;
    private SimpleContainer container;

    @BeforeEach void setUp() {
        bukkit = mockStatic(Bukkit.class);
        ulti = mockStatic(UltiTools.class);
        var plugin = mock(UltiTools.class);
        ulti.when(UltiTools::getInstance).thenReturn(plugin);
        lifecycle = CommandTestSupport.lifecycle(plugin);
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord record) { messages.add(record.getMessage()); }
            @Override public void flush() { /* In-memory capture. */ }
            @Override public void close() { /* No resource. */ }
        });
        manager = new CommandManager(new CommandEngine(new StringNativeArgumentTypes(), logger));
        container = new SimpleContainer();
        module = mock(UltiToolsPlugin.class);
        when(module.getContext()).thenReturn(container);
        when(module.getPluginName()).thenReturn("module");
        container.registerSingleton("automatic", new Automatic());
        container.registerSingleton("manual", new Manual());
    }

    @AfterEach void tearDown() {
        ulti.close();
        bukkit.close();
    }

    @Test void oneLineNamesEveryManualExecutorNobodyRegistered() {
        var external = new SimpleContainer();
        external.registerSingleton("other", new OtherManual());
        manager.registerAll(module);
        manager.registerAllExternal(external("external", external));
        assertThat(messages).isEmpty();
        lifecycle.fire();
        assertThat(messages).singleElement().satisfies(message -> assertThat(message).contains(REPORT,
                "module (" + Manual.class.getName() + ")", "external (" + OtherManual.class.getName() + ")")
                .doesNotContain(Automatic.class.getName()));
        lifecycle.fire();
        assertThat(messages).hasSize(1);
    }

    @Test void anExecutorRegisteredBeforeOrAfterTheScanIsNotReported() {
        container.registerSingleton("other", new OtherManual());
        manager.register(module, Manual.class);
        manager.registerAll(module);
        manager.register(module, OtherManual.class);
        lifecycle.fire();
        assertThat(messages).isEmpty();
    }

    @Test void aRefusedManualExecutorIsReportedOnlyAsAConflict() {
        manager.register(module, Automatic.class, "", "", "manual");
        manager.register(module, Manual.class);
        manager.registerAll(module);
        lifecycle.fire();
        assertThat(messages).singleElement().satisfies(message -> assertThat(message)
                .contains("rejected", Automatic.class.getName(), Manual.class.getName()));
    }

    /** An author can put an executor into a hand-written command, which then has the label. */
    @Test void anExecutorWhoseOwnerRegisteredItsLabelAnotherWayIsNotReported() {
        container.registerSingleton("wrapper", wrapper("manual"));
        manager.registerAll(module);
        var external = new SimpleContainer();
        external.registerSingleton("other", new OtherManual());
        external.registerSingleton("wrapper", wrapper("othermanual"));
        manager.registerAllExternal(external("external", external));
        lifecycle.fire();
        assertThat(messages).isEmpty();
    }

    @Test void anExecutorWhoseLabelBelongsToAnotherOwnerIsReported() {
        manager.registerAll(module);
        var external = new SimpleContainer();
        external.registerSingleton("wrapper", wrapper("manual"));
        manager.registerAllExternal(external("external", external));
        lifecycle.fire();
        assertThat(messages).singleElement().satisfies(message -> assertThat(message)
                .contains(REPORT, "module (" + Manual.class.getName() + ")"));
    }

    private static ExternalPluginAdapter external(String name, SimpleContainer container) {
        var adapter = mock(ExternalPluginAdapter.class);
        when(adapter.getContext()).thenReturn(container);
        when(adapter.getPluginName()).thenReturn(name);
        return adapter;
    }

    private static BrigadierCommand wrapper(String label) {
        return () -> LiteralArgumentBuilder.<CommandSourceStack>literal(label).executes(context -> 1).build();
    }

    @Test void anUnloadedOwnerIsNotReported() {
        manager.registerAll(module);
        manager.unregisterAll(module);
        lifecycle.fire();
        assertThat(messages).isEmpty();
    }

    @Test void whichOfTwoClassesKeepsASharedRootFollowsTheBeanNames() {
        container.registerSingleton("zeta", new LateName());
        container.registerSingleton("beta", new EarlyName());
        manager.registerAll(module);
        assertThat(messages).singleElement().satisfies(message -> assertThat(message)
                .contains("/shared from module (" + LateName.class.getName() + ")",
                        "conflicts with module (" + EarlyName.class.getName() + ")", "rejected"));
    }

    @CmdExecutor(alias = "automatic")
    static class Automatic extends Base { }
    @CmdExecutor(alias = "manual", manualRegister = true)
    static class Manual extends Base { }
    @CmdExecutor(alias = "othermanual", manualRegister = true)
    static class OtherManual extends Base { }
    @CmdExecutor(alias = "shared")
    static class EarlyName extends Base { }
    @CmdExecutor(alias = "shared")
    static class LateName extends Base { }

    abstract static class Base extends BaseCommandExecutor {
        @CmdMapping(format = "ping") public void ping() { /* Registration fixture. */ }
        @Override protected void handleHelp(CommandSender sender) { /* Registration fixture. */ }
    }
}
