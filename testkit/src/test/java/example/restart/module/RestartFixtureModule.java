package example.restart.module;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;

import java.util.ArrayList;
import java.util.List;

/** A module that stores one kind of note and deliberately forgets the other. */
@UltiToolsModule
public final class RestartFixtureModule extends UltiToolsPlugin {
    final List<String> unsaved = new ArrayList<>();
    boolean failOnUnregister;

    @Override
    protected void onUnregister() {
        if (failOnUnregister) {
            throw new IllegalStateException("Fixture onUnregister failed");
        }
    }
}
