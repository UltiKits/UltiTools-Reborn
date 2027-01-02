package com.ultikits.ultitools.manager;

import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.exceptions.Refusal;
import com.ultikits.ultitools.manager.PlayerHoldRecord.Unreadable;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;
import com.ultikits.ultitools.services.PlayerHolds;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.ui.runtime.InventoryHold;
import java.io.File;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.stream.Collectors;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * Takes from players and gives back for every {@link PlayerHolds}. The record in the player's own data is the only
 * state. Between writing it and clearing the player no event is called and nothing is saved, so every saved file has
 * either the originals in the inventory or the record beside a cleared one. Giving back replaces, so a repetition is
 * harmless. Server thread only.
 */
@ApiStatus.Internal
final class PlayerHoldManager implements Listener {
    /** Screens that give their contents back on closing. A result slot is counted as well, which only refuses more. */
    private static final Set<InventoryType> RETURNING = EnumSet.of(InventoryType.ANVIL, InventoryType.BEACON,
            InventoryType.CARTOGRAPHY, InventoryType.ENCHANTING, InventoryType.GRINDSTONE, InventoryType.LOOM,
            InventoryType.MERCHANT, InventoryType.SMITHING, InventoryType.STONECUTTER);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss zzz", Locale.ENGLISH)
            .withZone(ZoneId.systemDefault());

    /** What is going on when a player gets their things back. */
    private enum Moment {
        JOIN, PLAYING, STOP,
        /** The connection has ended: closing a screen now would drop its items into the world. */
        QUIT
    }

    private final PluginManager plugins;
    private final long started = System.currentTimeMillis();
    File spigotFile = new File("spigot.yml");
    private @Nullable Boolean savingDisabled;
    /** Whose stored items could not be read when they were to be given back; the rest of the record may be readable. */
    private final Set<UUID> unreadable = new HashSet<>();
    /** Whose screen is being closed for a call that has not finished. */
    private final Set<UUID> closing = new HashSet<>();

    PlayerHoldManager(PluginManager plugins) { this.plugins = plugins; }

    /** Names are the identity on purpose: a new version or a restarted module still owns what the old one took. */
    static String ownerId(Object ownerToken, String name) {
        return (ownerToken instanceof UltiToolsPlugin ? "module:" : "plugin:") + name;
    }

    Owned serviceFor(Object ownerToken, String name) { return new Owned(this, ownerId(ownerToken, name)); }

    /** Whose game the inventory of a player belongs to, seen from this host. */
    Function<Player, InventoryHold> seenBy(String owner) {
        return player -> {
            if (!PlayerHoldRecord.exists(player)) { return InventoryHold.NONE; }
            try {
                PlayerHoldRecord held = PlayerHoldRecord.read(player);
                if (!held.parts().contains(PlayerHolds.Part.INVENTORY)) { return InventoryHold.NONE; }
                return owner.equals(held.owner()) && !unreadable.contains(player.getUniqueId())
                        ? InventoryHold.OWN : InventoryHold.FOREIGN;
            } catch (Unreadable nobodyCanEndIt) { // So what the player carries beside it is not void for its owner either.
                return InventoryHold.FOREIGN;
            }
        };
    }

    static final class Owned implements PlayerHolds {
        private final PlayerHoldManager manager;
        private final String owner;
        private boolean unloaded;

        Owned(PlayerHoldManager manager, String owner) {
            this.manager = manager;
            this.owner = owner;
        }

        /** The host's own teardown code still has to run, so what it holds is handed back on the next tick. */
        void unload() {
            unloaded = true;
            manager.sweepSoon();
        }
        @Override public void take(Player player, Part... parts) {
            requireServerThread(player);
            if (parts.length == 0) { throw new IllegalArgumentException("Name at least one part to take"); }
            if (unloaded) { throw new IllegalStateException("Owner unloaded: " + owner); }
            if (manager.closing.contains(player.getUniqueId())) {
                throw new IllegalStateException("PlayerHolds is closing the screen of " + player.getName()
                        + " for another call: call take on the next tick");
            }
            manager.take(owner, player, EnumSet.copyOf(Arrays.asList(parts)));
        }
        @Override public boolean giveBack(Player player) {
            if (!isHeld(player)) { return true; }
            if (manager.closing.contains(player.getUniqueId())) { return false; }
            if (manager.giveBack(player, Moment.PLAYING)) { return true; }
            // A cancelled death has no respawn: look again when the event is over.
            manager.sweepSoon();
            return false;
        }
        @Override public boolean isHeld(Player player) {
            requireServerThread(player);
            return owner.equals(PlayerHoldRecord.ownerOf(player));
        }
        private static void requireServerThread(Player player) {
            Objects.requireNonNull(player, "player");
            if (!Bukkit.isPrimaryThread()) { throw new IllegalStateException("PlayerHolds requires the server thread"); }
        }
    }

    private void take(String owner, Player player, Set<PlayerHolds.Part> parts) {
        if (alreadyTaken(owner, player, parts)) { return; }
        refuseUnlessPossible(owner, player);
        ItemStack[] originals = null;
        byte[] items = null;
        if (parts.contains(PlayerHolds.Part.INVENTORY)) {
            if (!fits(player.getInventory(), looseItems(player))) { throw refusal(ManagerKeys.HOLD_REFUSED_FULL); }
            boolean settled = endScreens(player, true);
            // Closing calls events, in which other plugins can do anything.
            if (alreadyTaken(owner, player, parts)) { return; }
            refuseUnlessPossible(owner, player);
            if (!settled || !looseItems(player).isEmpty()) { throw refusal(ManagerKeys.HOLD_REFUSED_FULL); }
            originals = player.getInventory().getContents();
            items = serialize(originals);
        }
        var record = new PlayerHoldRecord(owner, System.currentTimeMillis(), false, parts, items,
                player.getLevel(), player.getExp(), player.getTotalExperience());
        try {
            record.write(player);
            if (originals != null) { player.getInventory().clear(); }
            if (parts.contains(PlayerHolds.Part.EXPERIENCE)) { setExperience(player, 0, 0, 0); }
        } catch (RuntimeException | Error failure) {
            restore(player, record, originals);
            throw failure;
        }
    }

    private boolean alreadyTaken(String owner, Player player, Set<PlayerHolds.Part> parts) {
        if (!PlayerHoldRecord.exists(player)) { return false; }
        if (unreadable.contains(player.getUniqueId())) { throw refusal(ManagerKeys.HOLD_UNREADABLE); }
        PlayerHoldRecord held;
        try {
            held = PlayerHoldRecord.read(player);
        } catch (Unreadable failure) {
            throw refusal(ManagerKeys.HOLD_UNREADABLE);
        }
        if (!held.owner().equals(owner)) {
            throw refusal(ManagerKeys.HOLD_REFUSED_BUSY, Arg.string("owner", held.owner().substring(held.owner().indexOf(':') + 1)));
        }
        if (held.due()) { // It ends as soon as possible, so it must not count as taken now.
            if (giveBack(player, Moment.PLAYING)) { return false; }
            throw refusal(player.isDead() ? ManagerKeys.HOLD_REFUSED_DEAD : ManagerKeys.HOLD_UNREADABLE);
        }
        if (!held.parts().containsAll(parts)) {
            throw new IllegalStateException(owner + " holds " + held.parts() + " of " + player.getName()
                    + " and cannot add to it: take all parts at once. Nothing was changed");
        }
        return true;
    }

    private void refuseUnlessPossible(String owner, Player player) {
        if (player.isDead()) { throw refusal(ManagerKeys.HOLD_REFUSED_DEAD); }
        if (savingDisabled == null) {
            savingDisabled = YamlConfiguration.loadConfiguration(spigotFile).getBoolean("players.disable-saving");
            if (savingDisabled) {
                log(Level.WARNING, owner + " cannot take a player's things: players.disable-saving is true in spigot.yml, "
                        + "so a crash would lose them. Set it to false and restart.", null);
            }
        }
        // An object from before a rejoin is not saved either.
        if (savingDisabled || !player.isPersistent() || Bukkit.getPlayer(player.getUniqueId()) != player) { // NOPMD - connection identity
            throw refusal(ManagerKeys.HOLD_REFUSED_NOT_SAVED);
        }
    }

    private static Refusal refusal(MessageKey key, Arg... args) { return Refusal.of(Text.of(key, args)); }

    /** What the player gets back when the open screen closes. */
    private static List<ItemStack> looseItems(Player player) {
        List<ItemStack> items = new ArrayList<>(List.of(player.getItemOnCursor()));
        InventoryView open = player.getOpenInventory();
        if (open.getTopInventory() instanceof CraftingInventory crafting) {
            items.addAll(Arrays.asList(crafting.getMatrix()));
        } else if (RETURNING.contains(open.getType())) {
            items.addAll(Arrays.asList(open.getTopInventory().getContents()));
        }
        items.removeIf(item -> item == null || item.isEmpty());
        return items;
    }

    private static boolean fits(PlayerInventory inventory, List<ItemStack> items) {
        ItemStack[] storage = inventory.getStorageContents();
        Inventory room = Bukkit.createInventory(null, storage.length);
        room.setContents(storage);
        return room.addItem(items.stream().map(ItemStack::clone).toArray(ItemStack[]::new)).isEmpty();
    }

    /** The items as bytes that were read back, or a refusal that names the first slot that cannot be stored. */
    private static byte[] serialize(ItemStack[] contents) {
        byte[] bytes = readableBytes(contents);
        if (bytes != null) { return bytes; }
        int slot = 0;
        while (slot < contents.length - 1 && readableBytes(contents[slot]) != null) { slot++; }
        throw refusal(ManagerKeys.HOLD_REFUSED_ITEM, Arg.number("slot", slot + 1));
    }

    private static byte @Nullable [] readableBytes(ItemStack... contents) {
        try {
            byte[] bytes = ItemStack.serializeItemsAsBytes(contents);
            ItemStack[] read = ItemStack.deserializeItemsFromBytes(bytes);
            return Arrays.equals(contents, read, (item, copy) -> sameStack(item, copy) ? 0 : 1) ? bytes : null;
        } catch (RuntimeException unsupported) { // NOPMD - Paper does not specify what it throws for an item it cannot write
            return null;
        }
    }

    private static boolean sameStack(@Nullable ItemStack item, @Nullable ItemStack copy) {
        boolean empty = item == null || item.isEmpty();
        return empty == (copy == null || copy.isEmpty())
                && (empty || item.getType() == copy.getType() && item.getAmount() == copy.getAmount());
    }

    /** @return whether nothing is held any more */
    private boolean giveBack(Player player, Moment moment) {
        if (!PlayerHoldRecord.exists(player)) {
            unreadable.remove(player.getUniqueId());
            return true;
        }
        try {
            PlayerHoldRecord held = PlayerHoldRecord.read(player);
            if (player.isDead()) {
                held.asDue().write(player);
                return false;
            }
            ItemStack[] items = held.readItems(player.getInventory().getContents().length);
            if (items != null) {
                endGame(player, moment);
                // Closing calls events, in which other plugins can do anything.
                if (!PlayerHoldRecord.exists(player) || player.isDead()) { return giveBack(player, moment); }
            }
            int gone = count(player.getInventory().getContents());
            restore(player, held, items);
            unreadable.remove(player.getUniqueId());
            if (held.taken() < started) { logLateReturn(player, held, items, gone); }
        } catch (Unreadable failure) {
            unreadable.add(player.getUniqueId());
            if (moment == Moment.JOIN || moment == Moment.PLAYING) { report(player, failure); }
            return false;
        }
        if (moment == Moment.PLAYING) { plugins.owedItems.handOverTo(player); }
        return true;
    }

    /** What screens and containers still return belongs to the game. Makes room for it, so that nothing drops. */
    private void endGame(Player player, Moment moment) {
        if (moment == Moment.PLAYING || moment == Moment.STOP) {
            player.getInventory().clear();
            player.setItemOnCursor(null);
            endScreens(player, false);
        }
        if (plugins.uiManager != null) { plugins.uiManager.runtime().endGame(player); }
    }

    /** Calls close events, whose listeners may call this service again. See {@code UiRuntime#settleReturns}. */
    private boolean endScreens(Player player, boolean keep) {
        closing.add(player.getUniqueId());
        try {
            player.closeInventory();
            return plugins.uiManager == null || plugins.uiManager.runtime().settleReturns(player, keep);
        } finally {
            closing.remove(player.getUniqueId());
        }
    }

    private static void logLateReturn(Player player, PlayerHoldRecord held, ItemStack @Nullable [] items, int gone) {
        log(Level.INFO, "Gave " + player.getName() + " back what " + held.owner() + " had taken on "
                + TIME.format(Instant.ofEpochMilli(held.taken())) + ": " + describe(held, items)
                + (items == null || gone == 0 ? "." : ". This replaced the " + gone + " items the player had."), null);
    }

    /** Calls no event. The record goes last: if anything fails before, all of it can be repeated. */
    private static void restore(Player player, PlayerHoldRecord held, ItemStack @Nullable [] items) {
        if (items != null) {
            player.setItemOnCursor(null);
            if (player.getOpenInventory().getTopInventory() instanceof CraftingInventory crafting) { crafting.clear(); }
            player.getInventory().setContents(items);
        }
        if (held.parts().contains(PlayerHolds.Part.EXPERIENCE)) {
            setExperience(player, held.level(), held.progress(), held.total());
        }
        PlayerHoldRecord.remove(player);
    }

    private static void setExperience(Player player, int level, float progress, int total) {
        player.setLevel(level);
        player.setExp(progress);
        player.setTotalExperience(total);
    }

    private static String describe(PlayerHoldRecord held, ItemStack @Nullable [] items) {
        return held.parts().stream().map(part -> part == PlayerHolds.Part.INVENTORY && items != null
                ? count(items) + " items" : "experience").collect(Collectors.joining(", "));
    }

    private static int count(ItemStack... items) {
        return Arrays.stream(items).filter(item -> item != null && !item.isEmpty()).mapToInt(ItemStack::getAmount).sum();
    }

    private static void report(Player player, Unreadable failure) {
        String name = player.getUniqueId() + ".dat";
        String file = "players/data/" + name + " in the main world folder (before Minecraft 26.1: playerdata/" + name + ")";
        log(Level.SEVERE, "What " + Objects.requireNonNullElse(PlayerHoldRecord.ownerOf(player), "an unknown owner") + " took from "
                + player.getName() + (failure.newer
                ? " can only be read by a newer version: " + failure.getMessage() + ". Nothing was changed. It stays in "
                + file + ": start the newer server and UltiTools versions that wrote it and let the player rejoin."
                : " is damaged: " + failure.getMessage() + ". Nothing was changed. It stays in " + file
                + ", in BukkitValues as " + PlayerHoldRecord.KEY + ". The player cannot be taken from again until the server is "
                + "stopped and that file is restored from a backup or that entry is removed."), failure);
        try {
            FrameworkMessages.messages().send(player, Text.of(ManagerKeys.HOLD_UNREADABLE));
        } catch (RuntimeException unavailable) {
            log(Level.WARNING, "Could not tell " + player.getName() + " about it", unavailable);
        }
    }

    /** First, so that other plugins see the player's own inventory. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) { giveBack(event.getPlayer(), Moment.JOIN); }

    /** Last, so that the authors' quit listeners clear the inventory of the game. The server saves after the event. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) { giveBack(event.getPlayer(), Moment.QUIT); }

    /** Also called for a return from the End, so only what is due. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onRespawn(PlayerPostRespawnEvent event) { giveBackIfOver(event.getPlayer()); }

    private void sweepSoon() {
        try {
            FrameworkScheduling.scheduler().global().run(() -> forEachPlayer(this::giveBackIfOver));
        } catch (RuntimeException stopping) { // NOPMD - no more ticks: giveBackAll follows, and otherwise the next join
            log(Level.FINE, "No tick follows to give back what was taken from players: " + stopping.getMessage(), null);
        }
    }

    private void giveBackIfOver(Player player) {
        try {
            if (PlayerHoldRecord.exists(player)) {
                PlayerHoldRecord held = PlayerHoldRecord.read(player);
                if (held.due() || !isLoaded(held.owner())) { giveBack(player, Moment.PLAYING); }
            }
        } catch (Unreadable failure) {
            log(Level.FINE, "Reported when " + player.getName() + " joined", failure);
        }
    }

    /** By name, so a new version keeps what the old one took, and a refused new version ends nothing. */
    private boolean isLoaded(String owner) {
        return plugins.pluginList.stream().anyMatch(module -> owner.equals("module:" + module.getPluginName()))
                || ExternalPluginLifecycle.externalAssemblies(plugins).stream().anyMatch(assembly ->
                owner.equals("plugin:" + assembly.host().name()));
    }

    /** At a server stop, after the teardown code of every host and before the server saves the players. */
    void giveBackAll() { forEachPlayer(player -> giveBack(player, Moment.STOP)); }

    private static void forEachPlayer(Consumer<Player> work) {
        for (Player player : Bukkit.getOnlinePlayers()) {
            try {
                work.accept(player);
            } catch (RuntimeException failure) { // NOPMD - one player's failure must not keep the others from their things
                log(Level.WARNING, "Could not give " + player.getName() + " back what was taken. It is tried again on the next join", failure);
            }
        }
    }

    private static void log(Level level, String message, @Nullable Throwable failure) {
        Bukkit.getLogger().log(level, "[UltiTools-API] " + message, failure);
    }
}
