package fixture.inprocess;

import com.ultikits.ultitools.interfaces.DataSteps;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.annotations.UltiToolsModule;

@UltiToolsModule
public class FixtureModule extends UltiToolsPlugin implements DataSteps {
    @DataSteps.Previous
    @Table("fixture_visits")
    public static class PreviousEntry extends BaseDataEntity<String> { }

    @Override
    public void declare(Steps steps) {
        steps.convert("first", PreviousEntry.class, Visit.class, (old, next) -> true);
    }


    @Table("fixture_visits")
    public static class Visit extends BaseDataEntity<String> {
    }

    @Override
    public boolean registerSelf() {
        getLogger().info("Fixture module registered");
        return true;
    }
    @Override
    public void onUnregister() {
        FixtureBootstrap.stops++;
    }
}
