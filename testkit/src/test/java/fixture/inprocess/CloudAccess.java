package fixture.inprocess;

import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.websocket.CloudPlayerLinks;
import com.ultikits.ultitools.websocket.SensitiveCommandRegistry;

/** Receives both UltiCloud objects as constructor arguments, so a plain unit test can pass its own. */
@Service
public class CloudAccess {
    public final CloudPlayerLinks playerLinks;
    public final SensitiveCommandRegistry sensitiveCommands;

    public CloudAccess(CloudPlayerLinks playerLinks, SensitiveCommandRegistry sensitiveCommands) {
        this.playerLinks = playerLinks;
        this.sensitiveCommands = sensitiveCommands;
    }
}
