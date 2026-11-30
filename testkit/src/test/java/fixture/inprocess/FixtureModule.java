package fixture.inprocess;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.annotations.UltiToolsModule;

@UltiToolsModule(additionalEntities = FixtureNote.class)
public class FixtureModule extends UltiToolsPlugin {

    @Table("fixture_visits")
    public static class Visit extends BaseDataEntity<String> {
    }

    @Override
    public boolean registerSelf() {
        return true;
    }
    @Override
    public void onUnregister() {
        FixtureBootstrap.stops++;
    }
}
