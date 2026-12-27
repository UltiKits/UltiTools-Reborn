package com.ultikits.ultitools.ui.container;

import com.ultikits.ultitools.ui.ContainerChanges;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.ApiStatus;

/** Net contributor credit in transfer order, independent of container layout. */
@ApiStatus.Internal
final class ContributionLedger {
    private final List<Contribution> entries = new ArrayList<>();
    private final List<ItemStack> taken = new ArrayList<>();
    // Per player, put-ins minus take-outs: a similar item is in one of the two lists, never in both.
    private final List<Contribution> surpluses = new ArrayList<>();
    private final List<Contribution> deficits = new ArrayList<>();
    /** The accounts of {@link #gameAccount}: whose each is, the nil UUID after {@link #endGame}. */
    private final Map<UUID, UUID> games = new HashMap<>();

    /** A second account for what a player moves while the container's owner holds their own inventory. */
    UUID gameAccount(UUID player) {
        for (Map.Entry<UUID, UUID> game : games.entrySet()) {
            if (game.getValue().equals(player)) { return game.getKey(); }
        }
        UUID account = UUID.randomUUID();
        games.put(account, player);
        return account;
    }
    /** The player has their own inventory again: what they put in from the other one is nobody's now. */
    void endGame(UUID player) { games.replaceAll((account, owner) -> owner.equals(player) ? new UUID(0, 0) : owner); }

    ContributionLedger copy() {
        ContributionLedger copy = new ContributionLedger();
        copy.games.putAll(games);
        copy.entries.addAll(copies(entries));
        copy.taken.addAll(StackMath.copies(taken));
        copy.surpluses.addAll(copies(surpluses));
        copy.deficits.addAll(copies(deficits));
        return copy;
    }
    private static List<Contribution> copies(List<Contribution> source) {
        return source.stream().map(entry -> new Contribution(entry.player, entry.item)).toList();
    }

    void put(UUID player, ItemStack item) {
        if (item.isEmpty()) { return; }
        entries.add(new Contribution(player, StackMath.copy(item)));
        offset(deficits, surpluses, player, item, item.getAmount());
    }
    void take(UUID player, ItemStack item, int amount) {
        int left = takePass(entries, player, item, amount, true);
        left = takePass(entries, player, item, left, false);
        entries.removeIf(entry -> entry.item.isEmpty());
        if (left > 0) { taken.add(StackMath.amount(item, left)); }
        offset(surpluses, deficits, player, item, amount);
    }
    @SuppressWarnings("PMD.CompareObjectsWithEquals") // Asks which of the two lists this is; equal content is not the question.
    private void offset(List<Contribution> opposite, List<Contribution> target, UUID player, ItemStack item,
            int amount) {
        int left = takePass(opposite, player, item, amount, true);
        opposite.removeIf(entry -> entry.item.isEmpty());
        if (left <= 0) { return; }
        for (int index = target.size() - 1; index >= 0; index--) {
            Contribution latest = target.get(index);
            if (!latest.item.isSimilar(item)) { continue; }
            if (latest.player.equals(player)) {
                latest.item = StackMath.amount(item, StackMath.count(latest.item) + left);
                return;
            }
            if (target == surpluses) { break; } // Joining an earlier entry would change which put-ins are the oldest.
        }
        target.add(new Contribution(player, StackMath.amount(item, left)));
    }
    private static int takePass(List<Contribution> from, UUID player, ItemStack item, int count, boolean own) {
        int left = count;
        for (Contribution entry : from) {
            if (left == 0) { break; }
            if (entry.player.equals(player) == own && entry.item.isSimilar(item)) {
                int removed = Math.min(left, StackMath.count(entry.item));
                entry.item = StackMath.amount(entry.item, StackMath.count(entry.item) - removed);
                left -= removed;
            }
        }
        return left;
    }
    ContainerChanges snapshot() {
        // What one player still holds of the container is covered by the others' oldest put-ins, then by the baseline.
        List<Contribution> credits = copies(surpluses);
        deficits.forEach(entry -> takePass(credits, entry.player, entry.item, StackMath.count(entry.item), false));
        Map<UUID, List<ItemStack>> by = new LinkedHashMap<>();
        credits.stream().filter(entry -> !entry.item.isEmpty())
                .forEach(entry -> by.computeIfAbsent(games.getOrDefault(entry.player, entry.player), ignored -> new ArrayList<>()).add(entry.item));
        return new Changes(entries.stream().map(entry -> entry.item).toList(), taken, by);
    }
    void clear() { entries.clear(); taken.clear(); surpluses.clear(); deficits.clear(); games.clear(); }

    private static final class Contribution {
        final UUID player;
        ItemStack item;
        Contribution(UUID player, ItemStack item) { this.player = player; this.item = item; }
    }
    private static final class Changes implements ContainerChanges {
        private final List<ItemStack> put;
        private final List<ItemStack> taken;
        private final Map<UUID, List<ItemStack>> by = new LinkedHashMap<>();
        Changes(List<ItemStack> put, List<ItemStack> taken, Map<UUID, List<ItemStack>> by) {
            this.put = StackMath.merged(put);
            this.taken = StackMath.merged(taken);
            by.forEach((player, items) -> this.by.put(player, StackMath.merged(items)));
        }
        @Override public boolean isEmpty() { return put.isEmpty() && taken.isEmpty(); }
        @Override public List<ItemStack> putIn() { return StackMath.copies(put); }
        @Override public List<ItemStack> takenOut() { return StackMath.copies(taken); }
        @Override public Map<UUID, List<ItemStack>> putInBy() {
            Map<UUID, List<ItemStack>> result = new LinkedHashMap<>();
            by.forEach((player, items) -> result.put(player, StackMath.copies(items)));
            return Collections.unmodifiableMap(result);
        }
    }
}
