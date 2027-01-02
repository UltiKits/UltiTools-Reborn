package example.smoke;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.CmdSender;
import com.ultikits.ultitools.annotations.command.CmdTarget;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.item.ItemSpec;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.Notice;
import com.ultikits.ultitools.ui.UiService;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;

@CmdExecutor(alias = "testkitsmokefixture")
public class SmokeFixtureCommand extends BaseCommandExecutor {
    private final JavaPlugin plugin;
    private final SmokeFixtureConfig config;
    private final SmokeFixtureClock clock;
    private final UiService ui;
    private final Scheduler scheduler;
    private final List<String> events = new ArrayList<>();

    public SmokeFixtureCommand(JavaPlugin plugin, SmokeFixtureConfig config, SmokeFixtureClock clock, UiService ui,
                               Scheduler scheduler) {
        this.plugin = plugin;
        this.config = config;
        this.clock = clock;
        this.ui = ui;
        this.scheduler = scheduler;
    }

    @CmdMapping(format = "greet <name>")
    public void greet(@CmdSender CommandSender sender, @CmdParam("name") String name) {
        sender.sendMessage(config.greeting() + " " + name);
    }

    /** A player parameter has its suggestions from the server itself. */
    @CmdMapping(format = "meet <player>")
    public void meet(@CmdSender CommandSender sender, @CmdParam("player") Player player) {
        sender.sendMessage("Met " + player.getName());
    }

    @CmdMapping(format = "store <label>")
    public void store(@CmdSender CommandSender sender, @CmdParam("label") String label) {
        var notes = UltiToolsAPI.getDataOperator(plugin, SmokeFixtureNote.class);
        notes.insert(new SmokeFixtureNote(label));
        notes.getAll().forEach(note -> sender.sendMessage("stored " + note.getLabel()));
    }

    @CmdMapping(format = "runs")
    public void runs(@CmdSender CommandSender sender) {
        sender.sendMessage(Integer.toString(clock.runs()));
    }

    @CmdTarget(CmdTarget.CmdTargetType.PLAYER)
    @CmdMapping(format = "chest")
    public void chest(@CmdSender Player player) {
        ui.show(player, Grid.builder(Text.plain("Smoke chest"), 1)
                .set(0, 4, ItemSpec.builder(Material.DIAMOND).build(), click -> events.add("clicked " + player.getName()))
                .build());
    }

    @CmdTarget(CmdTarget.CmdTargetType.PLAYER)
    @CmdMapping(format = "dialog")
    public void dialog(@CmdSender Player player) {
        ui.show(player, Notice.builder(Text.plain("Smoke dialog")).addBody(Text.plain("It works")).build());
    }

    /** Delivers a diamond to a full inventory and records for whom the drop is reserved. */
    @CmdTarget(CmdTarget.CmdTargetType.PLAYER)
    @CmdMapping(format = "overflow")
    public void overflow(@CmdSender Player player) {
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getStorageContents().length; slot++) {
            inventory.setItem(slot, new ItemStack(Material.STONE, 64));
        }
        ui.deliver(player, List.of(new ItemStack(Material.DIAMOND))).thenAccept(delivery ->
                player.getWorld().getNearbyEntitiesByType(Item.class, player.getLocation(), 5).stream()
                        .filter(item -> item.getItemStack().getType() == Material.DIAMOND)
                        .forEach(item -> events.add("dropped " + delivery.dropped().size() + " for the player "
                                + player.getUniqueId().equals(item.getOwner()))));
    }

    /** Runs a task where the player stands and another one on the player, and records whether each had its thread. */
    @CmdTarget(CmdTarget.CmdTargetType.PLAYER)
    @CmdMapping(format = "tasks")
    public void tasks(@CmdSender Player player) {
        record("region", scheduler.region(player.getLocation()));
        record("entity", scheduler.entity(player));
    }

    private void record(String name, TaskContext context) {
        context.runLater(1, () -> events.add(name + " task on its thread " + context.isCurrentThread()));
    }

    @CmdMapping(format = "events")
    public void events(@CmdSender CommandSender sender) {
        events.forEach(sender::sendMessage);
    }

    @Override
    protected void handleHelp(CommandSender sender) {
        sender.sendMessage("Usage: /testkitsmokefixture greet|meet|store|runs|chest|dialog|overflow|tasks|events");
    }
}
