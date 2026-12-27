package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.CommandContext;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.annotations.EnabledBy;
import com.ultikits.ultitools.annotations.EventListener;
import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.command.engine.CommandTestSupport;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.testutil.BindingTimingConfig;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.ReflectionUtil;
import com.ultikits.ultitools.utils.TestHelper;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockExpEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** {@code @EnabledBy} on a module's commands and listeners, and the load-time refusals of the new switches. */
@ExtendWith(CommandTestExtension.class)
@ExtendWith(FrameworkMessagesExtension.class)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class EnabledByTest {
    private static final String OFF = "This feature is turned off.";

    private final BindingTimingConfig config = new BindingTimingConfig();
    private final ListenerManager listeners = new ListenerManager();
    private final PluginManager manager = new PluginManager();
    private ServerMock server;
    private UltiToolsPlugin module;
    private SimpleContainer container;

    @CmdExecutor(alias = "warp", permission = "warp.use")
    @EnabledBy(config = BindingTimingConfig.class, key = "timer.enabled")
    public static class WarpCommands extends BaseCommandExecutor {
        int bodies;
        int helps;
        int completions;

        @CmdMapping(format = "to <count>")
        public void warp(@CmdParam(value = "count", suggest = "counts") int count) {
            bodies++;
        }

        public List<String> counts() {
            completions++;
            return List.of("1", "2");
        }

        @Override
        protected void handleHelp(CommandSender sender) {
            helps++;
        }
    }

    @EventListener
    @EnabledBy(config = BindingTimingConfig.class, key = "timer.enabled")
    public static class WarpListener implements Listener {
        int events;

        @EventHandler
        public void onExperience(BlockExpEvent event) {
            events++;
        }
    }

    @EnabledBy(config = BindingTimingConfig.class, key = "timer.enabled")
    public static class NeitherBean { }

    @EnabledBy(config = BindingTimingConfig.class, key = "timer.boxed-enabled")
    public static class BoxedSwitchListener implements Listener { }

    public static class UnitWithoutKeyBean {
        @Scheduled(period = 5, unit = TimeUnit.MINUTES)
        public void tick() {
            // Validation is what is asserted.
        }
    }

    public static class TooShortUnitBean {
        @Scheduled(config = BindingTimingConfig.class, periodKey = "timer.period", unit = TimeUnit.MILLISECONDS)
        public void tick() {
            // Validation is what is asserted.
        }
    }

    public static class SwitchWithoutConfigBean {
        @Scheduled(enabledKey = "timer.enabled", period = 20)
        public void tick() {
            // Validation is what is asserted.
        }
    }

    public static class NegativeDelayBean {
        @Scheduled(config = BindingTimingConfig.class, enabledKey = "timer.enabled", delay = -1)
        public void tick() {
            // Validation is what is asserted.
        }
    }

    public static class MinutesBean {
        @Scheduled(config = BindingTimingConfig.class, periodKey = "timer.period", unit = TimeUnit.MINUTES)
        public void tick() {
            // Scheduling is what is asserted.
        }
    }

    public static class MinutesAndLengthBean {
        @Scheduled(config = BindingTimingConfig.class, periodKey = "timer.period", delayKey = "timer.length", unit = TimeUnit.MINUTES)
        public void tick() {
            // Scheduling is what is asserted.
        }
    }

    public static class UnitOfALengthBean {
        @Scheduled(config = BindingTimingConfig.class, periodKey = "timer.length", unit = TimeUnit.MINUTES)
        public void tick() {
            // Validation is what is asserted.
        }
    }

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        var loader = MockBukkit.createMockPlugin().getPluginLoader();
        ConfigManager configs = mock(ConfigManager.class);
        module = mock(UltiToolsPlugin.class);
        container = new SimpleContainer();
        when(module.getPluginName()).thenReturn("WarpModule");
        when(module.getMinUltiToolsVersion()).thenReturn(71000);
        when(module.getContext()).thenReturn(container);
        when(configs.getConfigEntities(module, BindingTimingConfig.class)).thenReturn(List.of(config));
        TestHelper.mockUltiToolsInstance(framework -> {
            when(framework.getConfigManager()).thenReturn(configs);
            when(framework.getListenerManager()).thenReturn(listeners);
            when(framework.getPluginLoader()).thenReturn(loader);
            when(framework.isEnabled()).thenReturn(true);
        });
    }

    @AfterEach
    void tearDown() {
        listeners.unregisterAll(module);
        MockBukkitHelper.safeUnmock();
    }

    private void load(Object... beans) {
        for (Object bean : beans) {
            container.registerSingleton(bean.getClass().getSimpleName(), bean);
        }
        PluginManager.validateConfigBindings(module, container);
        listeners.registerAll(module);
    }

    private ReloadReport reload(boolean enabled) {
        config.setTimerEnabled(enabled);
        ReloadReport report = new ReloadReport();
        manager.applyReloadedConfigBindings(module, report);
        return report;
    }

    private static void fireEvent() throws Exception {
        var event = new BlockExpEvent(mock(Block.class), 1);
        for (var entry : event.getHandlers().getRegisteredListeners()) {
            entry.callEvent(event);
        }
    }

    private static String reply(PlayerMock player) {
        var message = player.nextComponentMessage();
        return message == null ? null : PlainTextComponentSerializer.plainText().serialize(message);
    }

    private PlayerMock permittedPlayer() {
        PlayerMock player = server.addPlayer();
        player.setOp(true);
        return player;
    }

    private static void run(BaseCommandExecutor executor, PlayerMock player, String... args) {
        CommandTestSupport.dispatch(executor, player, null, "warp", args);
    }

    @ParameterizedTest
    @ValueSource(strings = {"to 3", "to notANumber", "to", "help", "nonsense"})
    void everyUseOfASwitchedOffCommandGetsTheSameSingleReply(String input) {
        config.setTimerEnabled(false);
        WarpCommands executor = new WarpCommands();
        load(executor);
        PlayerMock player = permittedPlayer();

        run(executor, player, input.split(" "));

        assertThat(reply(player)).isEqualTo(OFF);
        assertThat(reply(player)).isNull();
        assertThat(executor.bodies + executor.helps).isZero();
    }

    @Test
    void aCommandFollowsTheReloadInBothDirectionsAndNotTheFieldAlone() {
        WarpCommands executor = new WarpCommands();
        load(executor);
        PlayerMock player = permittedPlayer();
        run(executor, player, "to", "3");
        assertThat(executor.bodies).isOne();

        config.setTimerEnabled(false);
        run(executor, player, "to", "3");
        assertThat(executor.bodies).as("no reload yet").isEqualTo(2);

        assertThat(reload(false).isPartial()).isFalse();
        run(executor, player, "to", "3");
        assertThat(executor.bodies).isEqualTo(2);
        assertThat(reply(player)).isEqualTo(OFF);

        reload(true);
        run(executor, player, "to", "3");
        assertThat(executor.bodies).isEqualTo(3);
    }

    @Test
    void aSenderWithoutPermissionGetsThePermissionRefusalNotTheOffReply() {
        config.setTimerEnabled(false);
        WarpCommands executor = new WarpCommands();
        load(executor);
        PlayerMock player = server.addPlayer();

        executor.refuseWhileOff(CommandContext.builder().sender(player)
                .commandName("warp").alias("warp").rawArgs(new String[0]).executorClass(WarpCommands.class)
                .executor(executor).build());

        assertThat(reply(player)).contains("warp.use");
        assertThat(reply(player)).isNull();
    }

    @Test
    void completionProvidersDoNotRunWhileTheCommandIsOff() {
        WarpCommands executor = new WarpCommands();
        load(executor);
        PlayerMock player = permittedPlayer();
        assertThat(CommandTestSupport.suggest(executor, player, null, "warp", new String[]{"to", ""})).contains("1", "2");
        int before = executor.completions;

        reload(false);

        assertThat(CommandTestSupport.suggest(executor, player, null, "warp", new String[]{"to", ""})).isEmpty();
        assertThat(executor.completions).isEqualTo(before);
    }

    @Test
    void aListenerReceivesEventsOnlyWhileOnAndIsNeverRegisteredTwice() throws Exception {
        WarpListener listener = new WarpListener();
        load(listener);
        fireEvent();
        assertThat(listener.events).isOne();

        reload(false);
        fireEvent();
        assertThat(listener.events).isOne();

        reload(true);
        reload(true);
        fireEvent();
        assertThat(listener.events).isEqualTo(2);
    }

    @Test
    void aListenerThatIsOffAtLoadStartsWithAReload() throws Exception {
        config.setTimerEnabled(false);
        WarpListener listener = new WarpListener();
        load(listener);
        fireEvent();
        assertThat(listener.events).isZero();

        reload(true);
        fireEvent();
        assertThat(listener.events).isOne();
    }

    @Test
    void aReloadDoesNotReviveAListenerTheModuleUnregistered() throws Exception {
        WarpListener listener = new WarpListener();
        load(listener);
        listeners.unregister(listener);

        reload(false);
        reload(true);
        fireEvent();

        assertThat(listener.events).isZero();
    }

    @Test
    void unloadingTheModuleDropsTheListenerSwitch() {
        load(new WarpListener());
        assertThat((Map<?, ?>) ReflectionUtil.getFieldValue(listeners, "switches")).hasSize(1);

        listeners.unregisterAll(module);

        assertThat((Map<?, ?>) ReflectionUtil.getFieldValue(listeners, "switches")).isEmpty();
    }

    @Test
    void anUnvalidatedReloadKeepsTheRunningStateAndReportsIt() {
        WarpCommands executor = new WarpCommands();
        load(executor);
        ReflectionUtil.setFieldValue(config, "lastInitIncomplete", true);

        assertThat(reload(false).getPartialReasons()).singleElement().asString()
                .contains("WarpCommands", "timer.enabled", "true");
        run(executor, permittedPlayer(), "to", "3");
        assertThat(executor.bodies).isOne();
    }

    @Test
    void unusableDeclarationsRefuseTheModule() {
        assertRefused(new NeitherBean(), "NeitherBean", "neither a BaseCommandExecutor nor a Listener");
        assertRefused(new BoxedSwitchListener(), "timer.boxed-enabled", "primitive boolean");
        assertRefused(new UnitWithoutKeyBean(), "unit = MINUTES", "always in ticks");
        assertRefused(new TooShortUnitBean(), "unit = MILLISECONDS", "SECONDS, MINUTES, HOURS or DAYS");
        assertRefused(new SwitchWithoutConfigBean(), "enabledKey", "no config class");
        assertRefused(new NegativeDelayBean(), "enabledKey 'timer.enabled'", "delay=-1");
    }

    @Test
    void aModuleAdmittingFrameworksThatIgnoreTheSwitchIsRefused() {
        when(module.getMinUltiToolsVersion()).thenReturn(790);
        assertRefused(new WarpListener(), "WarpListener", "api-version: 790", "api-version: 71000");
        assertRefused(new MinutesBean(), "MinutesBean.tick", "api-version: 71000");
    }

    private void assertRefused(Object bean, String... fragments) {
        SimpleContainer only = new SimpleContainer();
        only.registerSingleton("bean", bean);
        assertThatThrownBy(() -> PluginManager.validateConfigBindings(module, only)).hasMessageContainingAll(fragments);
    }

    @Test
    void aBoundTimingIsReadInItsUnitAtLoadAndReload() {
        config.setPeriodSeconds(2);
        var task = TaskManager.BoundTask.resolveAtLoad(UltiToolsPlugin.configOwner(module), new MinutesBean(),
                MinutesBean.class, method(MinutesBean.class), method(MinutesBean.class).getAnnotation(Scheduled.class));
        assertThat(task.periodTicks).isEqualTo(2 * 60 * 20);

        config.setPeriodSeconds((int) (ConfigBindings.MAX_TICK_SECONDS / 60) + 1);
        assertRefused(new MinutesBean(), "unit = MINUTES", "from 1 to " + ConfigBindings.MAX_TICK_SECONDS / 60);
    }

    @Test
    void aUnitAppliesOnlyToTheNumberBesideADuration() {
        config.setPeriodSeconds(2);
        config.setLength(Duration.ofSeconds(45));
        var task = TaskManager.BoundTask.resolveAtLoad(UltiToolsPlugin.configOwner(module), new MinutesAndLengthBean(),
                MinutesAndLengthBean.class, method(MinutesAndLengthBean.class),
                method(MinutesAndLengthBean.class).getAnnotation(Scheduled.class));
        assertThat(task.periodTicks).isEqualTo(2 * 60 * 20);
        assertThat(task.delayTicks).isEqualTo(45 * 20);

        // More than the largest number of minutes, but a length is always held to the limit in seconds.
        config.setLength(Duration.ofSeconds(ConfigBindings.MAX_TICK_SECONDS + 1));
        assertRefused(new MinutesAndLengthBean(), "timer.length", "whole number of seconds from 1 to " + ConfigBindings.MAX_TICK_SECONDS);
        assertRefused(new UnitOfALengthBean(), "unit = MINUTES", "binds only Duration settings", "remove unit");
    }

    private static Method method(Class<?> type) {
        try {
            return type.getMethod("tick");
        } catch (NoSuchMethodException missing) {
            throw new AssertionError(missing);
        }
    }
}
