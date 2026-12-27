package com.ultikits.ultitools.services;

import com.ultikits.ultitools.exceptions.Refusal;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;

/**
 * Takes a player's inventory and experience into safekeeping for the length of a game, and hands them back
 * unchanged, also after a quit, a crash or an unload. Inject it into a module or into a connected external plugin.
 *
 * <pre>{@code
 * @CmdMapping(format = "join")
 * public void join(@CmdSender Player player) {
 *     if (holds.isHeld(player)) return; // plays already: take would do nothing, but the sword would be given again
 *     holds.take(player, Part.INVENTORY, Part.EXPERIENCE); // last: check for a free place and so on before
 *     player.getInventory().addItem(new ItemStack(Material.WOODEN_SWORD));
 * }
 *
 * @EventHandler
 * public void onSign(PlayerInteractEvent event) {
 *     if (!isArenaSign(event.getClickedBlock())) return;
 *     event.setCancelled(true); // before taking or giving back in this event, see below
 *     try {
 *         holds.take(event.getPlayer(), Part.INVENTORY);
 *     } catch (Refusal no) {
 *         messages.send(event.getPlayer(), no.getText());
 *     }
 * }
 * }</pre>
 *
 * <p><b>Everything gained meanwhile is void.</b> Giving back replaces the inventory and the experience; it adds
 * nothing. Votes, {@code /give} and pick-ups of that time are gone as well, so give prizes with {@link OwedItems},
 * which wait until the player has their own inventory again. This does not suit a login screen or a staff mode that
 * must keep what was gained. Ender chests and other containers are not touched: a game that must not let items out
 * has to block them.
 *
 * <p><b>When it ends.</b> When you call {@link #giveBack}, and otherwise when the player quits, when your module
 * unloads or your plugin is disabled, and when the server stops. Your own code runs first: quit listeners below
 * {@code MONITOR}, {@code onUnregister()}, {@code @PreDestroy} and {@code onDisable()} may clear the inventory as
 * usual and call {@link #giveBack} or not. Replacing a module by a newer version ends nothing: when a version starts, it
 * should look for online players with {@link #isHeld}, and call {@code giveBack} if it does not go on with their game.
 * A death does not end it either: call {@code giveBack} in the death event if it should, and the player gets
 * everything on respawning.
 *
 * <p><b>Taking only one part.</b> What you do not take stays the player's own, also when they die during the game. In
 * the death event, clear only what belongs to your game: leave the dropped items alone if you took only the experience,
 * and the dropped experience if you took only the inventory.
 *
 * <p><b>Crashes.</b> The originals are stored in the player's own save file, together with the inventory. So after a
 * crash the file holds the state before or after {@link #take}, never half of it, and the player gets their things
 * back on joining. Nobody moves the player: send away whoever joins inside an arena.
 * <pre>{@code
 * @EventHandler
 * public void onJoin(PlayerJoinEvent event) {
 *     if (arena.contains(event.getPlayer().getLocation())) event.getPlayer().teleportAsync(lobby);
 * }
 * }</pre>
 *
 * <p><b>Inside events.</b> In a {@code PlayerInteractEvent}, {@code PlayerInteractEntityEvent} or
 * {@code PlayerInteractAtEntityEvent}, call {@code event.setCancelled(true)} before {@code take} or {@code giveBack};
 * otherwise the server finishes the interaction with the wrong item. In every other event about an item or an open
 * inventory, for example dropping, placing, consuming, shooting, picking up, clicking, dragging or closing, cancel the
 * event if it should have no effect, and call {@code take} or {@code giveBack} on the next tick; otherwise the server
 * can finish the event with the wrong inventory, also after it was cancelled.
 *
 * <p><b>Your own containers.</b> While you hold an inventory, what a {@code SlotContainer} of yours returns to that
 * player goes into the inventory of the game and is void with it. End a container that holds things the player owned
 * before you call {@code take}. A container can outlast the game, for example a chest of a team: what the player put
 * in while you held the inventory then no longer belongs to them, and its undelivered handler gets it with the UUID
 * {@code 00000000-0000-0000-0000-000000000000}. Discard it there. Containers of other modules and
 * {@code UiService.deliver} give nothing meanwhile: the items count as undelivered.
 *
 * <p><b>Known limitations.</b>
 * <ul>
 *   <li>Another plugin that replaces the whole inventory, clears the player's persistent data, or synchronises
 *       inventories between servers does not know about this. Give back before sending a player to another server,
 *       and with one inventory per world, teleport first and then take, and give back first and then teleport.</li>
 *   <li>Items that another plugin's screen returns to the player later belong to whatever inventory they have then.</li>
 *   <li>A plugin that kills the player in a quit listener at {@code MONITOR} can run after the hand-back.</li>
 *   <li>A plugin that does not declare {@code depend: [UltiTools]} can be disabled after UltiTools. Everything is
 *       handed back by then, so it must not clear inventories in {@code onDisable()}.</li>
 *   <li>If another plugin calls {@code Player#saveData()} off the server thread at the moment of the hand-back, the
 *       file can miss items until the next save; a crash before that loses them.</li>
 *   <li>If a record cannot be read, for example after a downgrade, the player keeps what they have and cannot be
 *       taken from again. The log says where the record is; no command removes it.</li>
 *   <li>The more data the inventory holds, the longer {@code take} needs. An inventory full of shulker boxes with
 *       written books can take a second or more, about as long as the server needs to save that player.</li>
 * </ul>
 *
 * <p><b>Owners.</b> The owner is the whole module or plugin, by its name. Two games of one module share one record:
 * if one gives back, the other holds nothing either. A player can be held by one owner at a time.
 *
 * <p>All methods throw {@link IllegalStateException} off the server thread.
 *
 * @since 7.14.0
 */
@ApiStatus.NonExtendable
public interface PlayerHolds {
    /** What can be taken. Constants may be added. */
    enum Part {
        /** All slots with armour and offhand. Afterwards the inventory is empty. */
        INVENTORY,
        /** Level, progress and total. Afterwards all three are zero. */
        EXPERIENCE
    }

    /**
     * Takes these parts, or throws and changes nothing: whoever reaches the next line may clear and equip the
     * player. Closes the player's open inventory first, which returns what lies on the cursor or in a crafting
     * grid. Returns normally if you hold all these parts already; the originals stay as they are.
     *
     * @param player who to take from
     * @param parts  what to take, at least one
     * @throws Refusal if it is not possible now, with the reason for the player: another owner holds this player, the
     *         player is dead, something on the cursor or in an open screen does not fit into the inventory, an item
     *         cannot be stored, or the server does not save this player. In commands and menu buttons the framework
     *         answers the player; elsewhere catch it
     * @throws IllegalArgumentException if {@code parts} is empty
     * @throws IllegalStateException if you hold the player but not all these parts, if your module or plugin has
     *         unloaded, or if a listener calls this while another call closes this player's screen
     */
    void take(@NotNull Player player, @NotNull Part... parts);

    /**
     * Hands back everything you hold of this player, replacing what they have now. Closes their open inventory first
     * if you hold theirs. Does nothing if you hold nothing. Still works while and after your module or plugin unloads.
     *
     * @return true if you hold nothing of the player any more. False if the player is dead and gets everything on
     *         respawning, if the record cannot be read, which is logged, or if a listener calls this while another
     *         call closes this player's screen
     */
    boolean giveBack(@NotNull Player player);

    /** Whether you hold anything of this player. Also works while and after your module or plugin unloads. */
    boolean isHeld(@NotNull Player player);
}
