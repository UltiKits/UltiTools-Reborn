package fixture.splitlayout;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import fixture.inprocess.FixtureModule;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/** Only SplitLayoutModule declares a Clock; FixtureModule answers with the framework's. */
@UltiToolsTest({SplitLayoutModule.class, FixtureModule.class})
class ModuleOwnClockTest {
    @Autowired private Clock clock;

    @Test
    void fieldReceivesTheClockOfTheModuleThatDeclaresOne() {
        assertThat(clock).isEqualTo(Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
    }
}
