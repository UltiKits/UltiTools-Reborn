package fixture.inprocess;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Messages;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;

@Service
public class GreetingService {
    @Autowired
    private Messages messages;
    @Autowired
    private FixtureModule module;

    public void greet(Player player) {
        messages.send(player, messages.key("greet.hello"),
                Arg.string("player", player.getName()));
    }

    /** Logs the way module authors do: the translated text without styles, in the server's language. */
    public void warnAbout(String name) {
        module.getLogger().warn(plain("greet.hello", name));
    }

    public void failFor(String name, Throwable cause) {
        module.getLogger().error(cause, plain("greet.hello", name));
    }

    private String plain(String path, String name) {
        return PlainTextComponentSerializer.plainText().serialize(
                messages.render(messages.key(path), Audience.empty(), Arg.string("player", name)));
    }
}
