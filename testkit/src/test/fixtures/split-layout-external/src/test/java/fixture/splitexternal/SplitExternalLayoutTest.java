package fixture.splitexternal;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Locale;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.ModuleEventHandler;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.events.ModuleEvent;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import fixture.splitexternal.features.Activity;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import static com.ultikits.ultitools.testkit.UltiToolsTestAssertions.assertExternalPluginConnected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@UltiToolsTest(externalPlugins = SplitExternalPlugin.class)
class SplitExternalLayoutTest {
    private static final String HELLO = "splitexternal hello";
    private static final Component GREETING = Component.text("Hello from the external plugin");

    private static SplitExternalPlugin plugin(ServerMock server) {
        return (SplitExternalPlugin) server.getPluginManager().getPlugin("SplitExternal");
    }

    private static Activity activity(ServerMock server) {
        var activity = plugin(server).activity();
        assertThat(activity).as("activity installed by the external container").isNotNull();
        return activity;
    }

    @Test
    void testOutputComesFirstForTheSharedPackage(ServerMock server) throws Exception {
        var plugin = plugin(server);
        assertExternalPluginConnected(plugin);
        var testRoot = Path.of(getClass().getProtectionDomain().getCodeSource().getLocation().toURI());
        var pluginRoot = Path.of(SplitExternalPlugin.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        String packagePath = SplitExternalPlugin.class.getPackageName().replace('.', '/');
        assertThat(testRoot.endsWith("target/test-classes")).isTrue();
        assertThat(pluginRoot).isEqualTo(testRoot.resolveSibling("split-layout-external/classes"));
        // External containers use the runtime plugin's loader, not the test's loader.
        var runtimeLoader = plugin.getClass().getClassLoader();
        var sourceLoader = SplitExternalPlugin.class.getClassLoader();
        assertThat(plugin.getClass().getSuperclass()).isSameAs(SplitExternalPlugin.class);
        assertThat(runtimeLoader).isNotSameAs(sourceLoader);
        assertThat(sourceLoader).isSameAs(getClass().getClassLoader());
        assertThat(sourceLoader.loadClass(Activity.class.getName())).isSameAs(Activity.class);
        // Entity discovery asks the runtime loader, which delegates to the same Visit class.
        assertThat(runtimeLoader.loadClass(Visit.class.getName())).isSameAs(Visit.class);
        var first = runtimeLoader.getResource(packagePath);
        assertThat(first).isNotNull();
        assertThat(Path.of(first.toURI())).isEqualTo(testRoot.resolve(packagePath));
    }

    @Test
    void dispatchesTheAnnotatedCommand(ServerMock server) {
        var player = server.addPlayer();
        assertHello(player);
    }

    private static void assertHello(PlayerMock player) {
        assertThat(player.performCommand(HELLO)).isTrue();
        assertThat(player.nextComponentMessage()).isEqualTo(GREETING);
    }

    @Test
    void dispatchesToTheBukkitListener(ServerMock server) {
        assertThat(sneak(server, server.addPlayer())).isTrue();
    }

    private static boolean sneak(ServerMock server, Player player) {
        var event = new PlayerToggleSneakEvent(player, true);
        server.getPluginManager().callEvent(event);
        return event.isCancelled();
    }

    @Test
    void deliversTheModuleEvent() {
        var ping = new Activity.Ping();
        UltiToolsAPI.getEventBus().publish(ping);
        assertThat(ping.deliveries).isOne();
    }

    @Test
    void roundTripsTheOwnedEntityButRefusesTheTestEntity(ServerMock server) {
        var plugin = plugin(server);
        var operator = UltiToolsAPI.getDataOperator(plugin, Visit.class);
        var visit = new Visit();
        visit.setId("directory");
        visit.setLabel("external visit");
        operator.insert(visit);
        var stored = operator.getById(visit.getId());
        assertThat(stored).isExactlyInstanceOf(Visit.class);
        assertThat(stored.getLabel()).isEqualTo("external visit");
        assertThatThrownBy(() -> UltiToolsAPI.getDataOperator(plugin, TestVisit.class))
                .isInstanceOfSatisfying(DataAccessException.class,
                        failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.ENTITY_NOT_OWNED));
    }

    @Test
    void rendersTheInjectedPluginCatalogue(ServerMock server) {
        var messages = activity(server).messages;
        assertThat(messages.render(messages.key("visit.welcome"), Locale.ENGLISH))
                .isEqualTo(Component.text("Welcome from the external directory", NamedTextColor.GREEN));
    }

    @Test
    void runsOncePerSchedulerTick(ServerMock server) {
        var activity = activity(server);
        int before = activity.ticks;
        server.getScheduler().performTicks(3);
        assertThat(activity.ticks - before).isEqualTo(3);
    }

    @Test
    void injectsTheConfigurationBeanInTheScannedService(ServerMock server) {
        var activity = activity(server);
        assertThat(activity).isExactlyInstanceOf(Activity.class);
        assertThat(activity.greeting.text()).isEqualTo("From the factory");
    }

    @Test
    void injectsTheExternalInstanceForBothConstructorTypes(ServerMock server) {
        var activity = activity(server);
        assertThat(activity.owner).isSameAs(plugin(server));
        assertThat(activity.main).isSameAs(plugin(server));
    }

    @Test
    void evictsTheQuittingPlayerFromTheManagedCache(ServerMock server) {
        var player = server.addPlayer();
        var other = server.addPlayer();
        var cache = activity(server).players;
        cache.add(player.getUniqueId());
        cache.add(other.getUniqueId());
        player.disconnect();
        assertThat(cache).doesNotContain(player.getUniqueId()).contains(other.getUniqueId());
    }

    @Test
    void pluginKeepsItsOwnClock(ServerMock server) {
        assertThat(activity(server).clock).isEqualTo(Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
    }

    @Test
    void interceptsTheInjectedRecoveryService(ServerMock server) {
        assertThat(activity(server).recovery.read()).isEqualTo("recovered");
    }

    @Test
    void doesNotRegisterTheTestOutputService() {
        var probe = new TestProbe();
        UltiToolsAPI.getEventBus().publish(probe);
        assertThat(probe.handled).isFalse();
    }

    @Test
    void disconnectReleasesResourcesAndReconnectRestoresThem(ServerMock server) {
        var plugin = plugin(server);
        var player = server.addPlayer();
        int callsBefore = Activity.HelloCommand.calls();
        assertHello(player);
        assertThat(Activity.HelloCommand.calls()).isEqualTo(callsBefore + 1);
        assertThat(sneak(server, player)).isTrue();
        var oldActivity = activity(server);
        int before = oldActivity.ticks;
        server.getScheduler().performOneTick();
        assertThat(oldActivity.ticks).isEqualTo(before + 1);

        UltiToolsAPI.disconnect(plugin);
        try {
            assertThat(UltiToolsAPI.isConnected(plugin)).isFalse();
            // Paper retains the command tree's shape; an unbound handler must not answer.
            player.performCommand(HELLO);
            assertThat(Activity.HelloCommand.calls()).isEqualTo(callsBefore + 1);
            for (var reply = player.nextComponentMessage(); reply != null; reply = player.nextComponentMessage()) {
                assertThat(reply).isNotEqualTo(GREETING);
            }
            assertThat(sneak(server, player)).isFalse();
            server.getScheduler().performTicks(3);
            assertThat(oldActivity.ticks).isEqualTo(before + 1);
        } finally {
            UltiToolsAPI.connect(plugin);
        }

        assertExternalPluginConnected(plugin);
        assertHello(player);
        assertThat(Activity.HelloCommand.calls()).isEqualTo(callsBefore + 2);
        assertThat(sneak(server, player)).isTrue();
        var reconnected = activity(server);
        assertThat(reconnected).isNotSameAs(oldActivity);
        int initial = reconnected.ticks;
        server.getScheduler().performTicks(3);
        assertThat(reconnected.ticks).isEqualTo(initial + 3);
        assertThat(oldActivity.ticks).isEqualTo(before + 1);
    }

    @Table("split_external_test_visits")
    public static class TestVisit extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
    }

    public static class TestProbe extends ModuleEvent {
        boolean handled;
    }

    @Service
    public static class TestOnlyService {
        @ModuleEventHandler
        public void respond(TestProbe probe) {
            probe.handled = true;
        }
    }
}
