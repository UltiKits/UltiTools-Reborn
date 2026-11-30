package fixture.inprocess;

import com.ultikits.ultitools.bootstrap.ModuleBootstrap;
import com.ultikits.ultitools.bootstrap.ModuleBootstrapContext;

public class FixtureBootstrap implements ModuleBootstrap {
    public static boolean declareContent;
    public static int starts;
    public static int stops;

    @Override
    public void bootstrap(ModuleBootstrapContext context) {
        starts++;
        if (declareContent) {
            context.datapacks().embedded("fixture");
        }
    }
}
