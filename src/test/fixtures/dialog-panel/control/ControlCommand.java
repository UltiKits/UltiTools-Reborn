package demo.harbor.external;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.CmdSender;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.*;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;

@CmdExecutor(alias = "harborx", description = "Control dialogs for the released API")
public class ControlCommand extends BaseCommandExecutor {
    private final UiService ui;
    public ControlCommand(UiService ui) { this.ui = ui; }

    @CmdMapping(format = "<window> <viewer>")
    public void show(@CmdSender CommandSender sender, @CmdParam("window") String window,
                     @CmdParam("viewer") String name) {
        if (!(sender instanceof ConsoleCommandSender)) return;
        var player = Bukkit.getPlayerExact(name);
        if (player == null) { sender.sendMessage("Offline: " + name); return; }
        var boat = TextInput.builder("boat", Text.plain("Boat name")).maxLength(24).build();
        UiIntent<?> screen = switch (window) {
            case "route-en" -> Choice.<String>builder(Text.plain("Star Bay Harbor"))
                    .option("Go", Text.plain("Go")).option("Stay", Text.plain("Stay")).build();
            case "form-en" -> Form.builder(Text.plain("Name your boat")).input(boat).submit(Text.plain("Save")).build();
            default -> throw new IllegalArgumentException("Use route-en or form-en");
        };
        ui.show(player, screen).result().thenAccept(result -> {
            if (result.isCompleted() && result.value() instanceof FormResponse response) {
                sender.sendMessage("CONTROL Oak=" + "Oak".equals(response.get(boat)));
            } else sender.sendMessage("CONTROL " + result);
        });
    }
}
