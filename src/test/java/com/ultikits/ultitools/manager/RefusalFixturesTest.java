package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.mojang.brigadier.CommandDispatcher;
import com.ultikits.testfixtures.refusal.external.WarpPlugin;
import com.ultikits.testfixtures.refusal.module.HomeModule;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.command.engine.CommandEngine;
import com.ultikits.ultitools.command.engine.CommandTestSupport;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;
import com.ultikits.ultitools.text.internal.Catalogue;
import com.ultikits.ultitools.text.internal.ConfiguredLocaleResolver;
import com.ultikits.ultitools.text.internal.TextEngine;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.nio.file.Path;
import java.util.Locale;
import java.util.logging.Logger;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.command.MessageTarget;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockito.MockedStatic;

/** A module and a connected plugin refuse from an advised service, and each sender reads their own language. */
class RefusalFixturesTest {
    private static final String ENGLISH = "You can have at most 3 homes";
    private static final String CHINESE = "你最多只能设 3 个家";

    @TempDir Path folder;
    private ServerMock server;
    private SimpleContainer parent;
    private TextEngine texts;
    private PluginManager manager;
    private CommandTestSupport.Lifecycle lifecycle;
    private MockedStatic<UltiTools> singleton;
    private final Scheduler scheduler = mock(Scheduler.class);

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        MockBukkit.createMockPlugin("UltiTools");
        var logger = Logger.getAnonymousLogger();
        texts = new TextEngine(new ConfiguredLocaleResolver(() -> "auto", () -> "en", logger), logger);
        texts.publish(new Catalogue.Builder("homes", Locale.ENGLISH)
                .put(Locale.ENGLISH, "limit_reached", "<red>You can have at most <max> homes")
                .put(Locale.CHINESE, "limit_reached", "<red>你最多只能设 <max> 个家").build(), this);
        parent = new SimpleContainer();
        parent.registerSingleton("messages", texts.messagesFor("ultitools"));
        UltiTools framework = mock(UltiTools.class);
        DependenceManagers dependencies = mock(DependenceManagers.class);
        when(dependencies.getContext()).thenReturn(parent);
        when(framework.getDependenceManagers()).thenReturn(dependencies);
        when(framework.getDataFolder()).thenReturn(folder.toFile());
        when(framework.getLogger()).thenReturn(logger);
        when(framework.getDataStore()).thenReturn(mock(DataStore.class, CALLS_REAL_METHODS));
        when(framework.getConfigManager()).thenReturn(mock(ConfigManager.class));
        when(framework.getListenerManager()).thenReturn(mock(ListenerManager.class));
        when(framework.getConfig()).thenReturn(new YamlConfiguration());
        when(framework.isEnabled()).thenReturn(true);
        singleton = mockStatic(UltiTools.class, CALLS_REAL_METHODS);
        singleton.when(UltiTools::getInstance).thenReturn(framework);
        singleton.when(UltiTools::getPluginVersion).thenReturn(Integer.MAX_VALUE);
        manager = new PluginManager();
        when(framework.getPluginManager()).thenReturn(manager);
        TaskContext global = mock(TaskContext.class);
        when(global.isCurrentThread()).thenReturn(true);
        when(scheduler.global()).thenReturn(global);
        FrameworkScheduling.install(scheduler);
        lifecycle = CommandTestSupport.lifecycle(framework);
        when(framework.getCommandManager()).thenReturn(new CommandManager(new CommandEngine()));
    }

    @AfterEach
    void tearDown() {
        FrameworkScheduling.uninstall(scheduler);
        singleton.close();
        parent.close();
        texts.close();
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void aModuleRefusesInTheSendersLanguageAndTheNextTryRuns() throws Exception {
        var module = new HomeModule(folder);
        assertThat(manager.register(module)).isTrue();

        refusesEverySenderInTheirLanguage(lifecycle.fire().getDispatcher(), "home set full", "");
        refusesEverySenderInTheirLanguage(lifecycle.fire().getDispatcher(), "home set closed", "Closed: ");
        var player = player("Dana", Locale.ENGLISH);
        var dispatcher = lifecycle.fire().getDispatcher();
        dispatcher.execute("home set full", CommandTestSupport.source(player));
        dispatcher.execute("home set base", CommandTestSupport.source(player));
        dispatcher.execute("home set second", CommandTestSupport.source(player));

        assertThat(module.homes().names).as("the refused call left no cooldown, the next one did").containsExactly("base");
    }

    @Test
    void aConnectedPluginRefusesInTheSendersLanguageAndTheNextTryRuns() throws Exception {
        var plugin = MockBukkit.loadSimple(WarpPlugin.class);
        UltiToolsAPI.connect(plugin);
        try {
            var dispatcher = lifecycle.fire().getDispatcher();
            refusesEverySenderInTheirLanguage(dispatcher, "warp set full", "");
            refusesEverySenderInTheirLanguage(dispatcher, "warp set closed", "Closed: ");
            refusesEverySenderInTheirLanguage(dispatcher, "rawwarp", "");
            var player = player("Dana", Locale.ENGLISH);
            dispatcher.execute("warp set full", CommandTestSupport.source(player));
            dispatcher.execute("warp set base", CommandTestSupport.source(player));
            dispatcher.execute("warp set second", CommandTestSupport.source(player));

            assertThat(plugin.names).containsExactly("base");
        } finally {
            UltiToolsAPI.disconnect(plugin);
        }
    }

    private void refusesEverySenderInTheirLanguage(CommandDispatcher<CommandSourceStack> dispatcher, String input,
            String operatorsText) throws Exception {
        var english = player("Alice" + input.length(), Locale.US);
        var chinese = player("Bob" + input.length(), Locale.SIMPLIFIED_CHINESE);
        dispatcher.execute(input, CommandTestSupport.source(english));
        dispatcher.execute(input, CommandTestSupport.source(chinese));
        dispatcher.execute(input, CommandTestSupport.source(server.getConsoleSender()));

        assertThat(only(english)).isEqualTo(operatorsText + ENGLISH);
        assertThat(only(chinese)).isEqualTo(operatorsText + CHINESE);
        assertThat(only((MessageTarget) server.getConsoleSender())).as("the server's fallback language").isEqualTo(operatorsText + ENGLISH);
    }

    private PlayerMock player(String name, Locale locale) {
        var player = server.addPlayer(name);
        player.setLocale(locale);
        while (player.nextComponentMessage() != null) { /* Discard what joining sent. */ }
        return player;
    }

    private static String only(MessageTarget target) {
        var message = target.nextComponentMessage();
        assertThat(message).as("a reply").isNotNull();
        assertThat(target.nextComponentMessage()).as("nothing after it").isNull();
        return PlainTextComponentSerializer.plainText().serialize(message);
    }
}
