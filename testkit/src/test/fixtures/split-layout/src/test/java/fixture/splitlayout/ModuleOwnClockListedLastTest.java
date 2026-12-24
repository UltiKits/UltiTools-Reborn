package fixture.splitlayout;

import com.ultikits.ultitools.testkit.UltiToolsTest;
import fixture.inprocess.FixtureModule;

/** The same check when the module without a Clock is asked first. */
@UltiToolsTest({FixtureModule.class, SplitLayoutModule.class})
class ModuleOwnClockListedLastTest extends ModuleOwnClockTest {
}
