package fixture.catalogue;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;

/** Copied into a separate class directory or JAR for each catalogue test. */
public class CatalogueModule extends UltiToolsPlugin {
    @Override
    public boolean registerSelf() {
        return true;
    }
}
