package fixture.splitlayout;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import fixture.sibling.SiblingService;
import fixture.siblingscan.NestedSiblingService;
import org.junit.jupiter.api.Test;

@UltiToolsTest(SplitLayoutModule.class)
class SplitLayoutUndeclaredTest {
    @Autowired private SplitLayoutModule module;

    @Test
    void doesNotDiscoverAnUndeclaredSiblingOutput() {
        assertThat(module.getContext().getBean(SplitLayoutModule.GreetingService.class)).isNotNull();
        assertThat(module.getContext().getBeanNamesForType(SiblingService.class)).isEmpty();
        assertThatThrownBy(() -> module.getDataOperator(SiblingService.SiblingVisit.class))
                .isInstanceOfSatisfying(DataAccessException.class,
                        failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.ENTITY_NOT_OWNED));
    }

    @Test
    void doesNotScanUndeclaredSiblingOutputFromModuleConfiguration() {
        var context = module.getContext();

        context.processConfigurationClass(SplitLayoutModule.Startup.class);

        assertThat(context.getBeanNamesForType(NestedSiblingService.class)).isEmpty();
    }
}
