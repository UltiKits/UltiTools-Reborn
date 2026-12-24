package fixture.splitlayout;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import fixture.sibling.SiblingService;
import fixture.siblingscan.NestedSiblingService;
import fixture.splitdata.OutsideVisit.NestedModuleService;
import net.kyori.adventure.text.Component;
import org.bukkit.event.player.PlayerJoinEvent;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@UltiToolsTest(value = SplitLayoutModule.class, additionalModuleCodeSources =
        @UltiToolsTest.ModuleCodeSource(module = SplitLayoutModule.class, marker = SiblingService.class))
class SplitLayoutTest {
    @Autowired private SplitLayoutModule module;

    @Test
    void testOutputComesFirstForTheSharedPackage() throws Exception {
        var testRoot = SplitLayoutTest.class.getProtectionDomain().getCodeSource().getLocation();
        var moduleRoot = SplitLayoutModule.class.getProtectionDomain().getCodeSource().getLocation();
        String packagePath = getClass().getPackageName().replace('.', '/');
        var packageResource = module.getContext().getClassLoader().getResource(packagePath);

        assertThat(Path.of(testRoot.toURI()).getFileName().toString()).isEqualTo("test-classes");
        assertThat(Path.of(moduleRoot.toURI()).getFileName().toString()).isEqualTo("classes");
        assertThat(packageResource).isNotNull();
        assertThat(Path.of(packageResource.toURI())).isEqualTo(Path.of(testRoot.toURI()).resolve(packagePath));
    }

    @Test
    void moduleInjectsTheBukkitFrameworkPlugin(ServerMock server) {
        var startup = module.getContext().getBean(SplitLayoutModule.Startup.class);
        assertThat(startup.owner).isNotNull().isSameAs(server.getPluginManager().getPlugin("UltiTools"));
    }

    @Test
    void moduleScanTimeServiceRollsBack() {
        var startup = module.getContext().getBean(SplitLayoutModule.Startup.class);
        var visit = new SplitLayoutModule.Visit();
        visit.setId("refused");
        var operator = module.getDataOperator(SplitLayoutModule.Visit.class);
        assertThatThrownBy(() -> startup.writes.insertThenFail(module, visit))
                .isExactlyInstanceOf(IllegalStateException.class).hasMessage("after insert");
        assertThat(operator.getById(visit.getId())).isNull();
    }

    @Test
    void discoversTheModuleService() {
        assertThat(module.getContext().getBean(SplitLayoutModule.GreetingService.class)).isNotNull();
    }

    @Test
    void moduleKeepsItsOwnClock() {
        assertThat(module.getContext().getBean(SplitLayoutModule.GreetingService.class).clock)
                .isEqualTo(Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
    }

    @Test
    void discoversTheMarkerPackageFromASiblingOutput() throws Exception {
        var marker = SiblingService.class;
        var entryRoot = Path.of(SplitLayoutModule.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        var siblingRoot = Path.of(marker.getProtectionDomain().getCodeSource().getLocation().toURI());
        assertThat(entryRoot.resolve(marker.getPackageName().replace('.', '/'))).doesNotExist();
        assertThat(siblingRoot.getParent().getFileName().toString()).isEqualTo("split-layout-sibling");
        assertThat(module.getContext().getBean(marker)).isNotNull();
        assertThat(module.getDataOperator(SiblingService.SiblingVisit.class)).isNotNull();
    }

    @Test
    void scansDeclaredSiblingOutputFromModuleConfiguration() {
        var context = module.getContext();
        assertThat(context.getBeanNamesForType(NestedSiblingService.class)).isEmpty();

        context.processConfigurationClass(SplitLayoutModule.Startup.class);

        assertThat(context.getBean(NestedSiblingService.class)).isNotNull();
    }

    @Test
    void scansModuleOutputFromDeclaredSiblingConfiguration() {
        var context = module.getContext();
        assertThat(context.getBeanNamesForType(NestedModuleService.class)).isEmpty();

        context.processConfigurationClass(SiblingService.SiblingConfiguration.class);

        assertThat(context.getBean(NestedModuleService.class)).isNotNull();
    }

    @Test
    void doesNotDiscoverTheTestDoubleService() {
        assertThat(module.getContext().getBeanNamesForType(TestDoubleService.class)).isEmpty();
    }

    @Test
    void dispatchesTheModuleCommand(ServerMock server) {
        var player = server.addPlayer("Alex");
        while (player.nextComponentMessage() != null) {
            // Clear any messages from joining.
        }
        assertThat(player.performCommand("splitfixture greet")).isTrue();
        assertThat(player.nextComponentMessage()).isEqualTo(Component.text("Hello from the module"));
    }

    @Test
    void dispatchesToTheModuleListener(ServerMock server) {
        var event = new PlayerJoinEvent(server.addPlayer("Sam"), Component.empty());
        server.getPluginManager().callEvent(event);
        assertThat(event.joinMessage()).isEqualTo(Component.text("Joined the split-layout fixture"));
    }

    @Test
    void explainsUnclaimedTableOutsideBothModulePackages() {
        var entity = fixture.splitdata.OutsideVisit.class;
        assertThatThrownBy(() -> module.getDataOperator(entity))
                .isInstanceOfSatisfying(DataAccessException.class, failure -> {
                    assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.ENTITY_NOT_OWNED);
                    assertThat(failure).hasMessage("Entity " + entity.getName() + " is not registered to '"
                            + module.getPluginName() + "'. In a class directory, automatic discovery covers only "
                            + "these scan packages and their subpackages: fixture.splitlayout, fixture.sibling. "
                            + "A module JAR is scanned in full. Add the class to "
                            + "@UltiToolsModule(additionalEntities = {OutsideVisit.class}), keeping existing entries, "
                            + "or move the entity under one of the listed scan packages.");
                });
    }

    @Test
    void explicitlyDeclaredTableOutsideBothPackagesRoundTripsThroughSqlite() {
        var row = new fixture.splitdata.OutsideVisit.DeclaredVisit();
        row.setId("explicit-visit");
        var operator = module.getDataOperator(fixture.splitdata.OutsideVisit.DeclaredVisit.class);
        operator.insert(row);
        assertThat(operator.getById(row.getId()).getId()).isEqualTo(row.getId());
    }

    @Test
    void givesNoPackageAdviceForTableInSeparateTestOutput() {
        var entity = fixture.externaldata.SiblingEntry.class;
        assertThat(entity.getProtectionDomain().getCodeSource().getLocation())
                .isEqualTo(getClass().getProtectionDomain().getCodeSource().getLocation())
                .isNotEqualTo(SplitLayoutModule.class.getProtectionDomain().getCodeSource().getLocation());
        assertThatThrownBy(() -> module.getDataOperator(entity)).isInstanceOf(DataAccessException.class)
                .hasMessage("Entity " + entity.getName() + " is not registered to '" + module.getPluginName()
                        + "' -- use the owning module's exposed service or the EventBus instead.");
    }

    @Test
    void onlyGrantsEntityOwnershipForTheModuleOutput() {
        assertThat(module.getDataOperator(SplitLayoutModule.Visit.class)).isNotNull();
        assertThatThrownBy(() -> module.getDataOperator(TestVisit.class))
                .isInstanceOfSatisfying(DataAccessException.class,
                        failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.ENTITY_NOT_OWNED));
    }

    @Service
    public static class TestDoubleService {
    }

    @Table("split_layout_test_visits")
    public static class TestVisit extends BaseDataEntity<String> {
    }
}
