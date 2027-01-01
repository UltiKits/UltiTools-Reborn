package fixture.external;

import com.ultikits.ultitools.interfaces.DataSteps;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.api.UltiToolsAPI;

public class ExternalFixturePlugin extends AuthorPluginBase implements DataSteps {
    @DataSteps.Previous
    @Table("external_entries")
    public static class PreviousEntry extends BaseDataEntity<String> { }

    @Override
    public void declare(Steps steps) {
        steps.convert("first", PreviousEntry.class, ExternalEntry.class, (old, next) -> true);
    }

    private static boolean omitConnect;
    private static boolean failDisable;
    private boolean disabledWhileFrameworkEnabled;
    public AssemblyProbe probe;

    public static void omitConnect(boolean omit) {
        omitConnect = omit;
    }

    public static void failDisable(boolean fail) {
        failDisable = fail;
    }

    @Override
    public void onEnable() {
        if (!omitConnect) {
            UltiToolsAPI.connect(this);
        }
    }

    @Override
    public void onDisable() {
        disabledWhileFrameworkEnabled = getServer().getPluginManager().isPluginEnabled("UltiTools");
        if (failDisable) {
            throw new IllegalStateException("fixture onDisable failed");
        }
        UltiToolsAPI.disconnect(this);
    }

    public boolean wasDisabledWhileFrameworkEnabled() {
        return disabledWhileFrameworkEnabled;
    }
}
