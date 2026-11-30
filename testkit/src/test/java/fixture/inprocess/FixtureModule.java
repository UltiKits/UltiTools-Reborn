package fixture.inprocess;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;

@UltiToolsModule(additionalEntities = FixtureNote.class)
public class FixtureModule extends UltiToolsPlugin {

    @Override
    public boolean registerSelf() {
        return true;
    }
    @Override
    public void onUnregister() {
        FixtureBootstrap.stops++;
    }
}
