package fixture.inprocess;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Messages;
import org.bukkit.entity.Player;

@Service
public class GreetingService {
    @Autowired
    private Messages messages;

    public void greet(Player player) {
        messages.send(player, messages.key("greet.hello"),
                Arg.string("player", player.getName()));
    }
}
