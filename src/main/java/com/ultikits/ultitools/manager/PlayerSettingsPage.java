package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.manager.PlayerToggleManager.Toggle;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;
import com.ultikits.ultitools.services.PlayerToggle;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.ui.Form;
import com.ultikits.ultitools.ui.FormResponse;
import com.ultikits.ultitools.ui.Notice;
import com.ultikits.ultitools.ui.ToggleInput;
import com.ultikits.ultitools.ui.UiResult;
import com.ultikits.ultitools.ui.UiService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.jetbrains.annotations.Nullable;

/** Shows a player every toggle that they can change or that the administrator set, and stores what they change. */
final class PlayerSettingsPage {
    private final PlayerToggleManager toggles;
    private final Supplier<UiService> ui;
    /** Ids whose default value threw, each logged once. */
    private final Set<String> failed = ConcurrentHashMap.newKeySet();
    /** Players whose choices could not be read when they last tried, so that trying again does not fill the log. */
    private final Set<UUID> unreadable = ConcurrentHashMap.newKeySet();

    /** A toggle the player can change, with its name as shown: an unloaded owner takes its texts with it. */
    private record Entry(Toggle toggle, Text name, ToggleInput input) { }

    PlayerSettingsPage(PlayerToggleManager toggles, Supplier<UiService> ui) {
        this.toggles = toggles;
        this.ui = ui;
    }

    /** Reads the player's choices again first, because another server may have changed them. */
    void open(Player player) {
        thenOnPlayer(player, toggles.reread(player.getUniqueId()), failure -> {
            if (failure == null) {
                unreadable.remove(player.getUniqueId());
                show(player);
            } else {
                if (unreadable.add(player.getUniqueId())) {
                    Bukkit.getLogger().log(Level.WARNING, "[UltiTools-API] Could not open the settings of " + player.getUniqueId()
                            + ". Further attempts are not logged until one succeeds", failure);
                }
                send(player, ManagerKeys.SETTINGS_UNREADABLE);
            }
        });
    }

    private void show(Player player) {
        List<Text> set = new ArrayList<>();
        List<Entry> entries = new ArrayList<>();
        for (Toggle toggle : toggles.current().values()) {
            if (toggle.reason(player) == PlayerToggle.Reason.NO_PERMISSION) { continue; }
            boolean on;
            try {
                on = toggle.isOn(player);
            } catch (RuntimeException broken) { // NOPMD - one author's default value must not take the page from the others
                if (failed.add(toggle.id())) {
                    Bukkit.getLogger().log(Level.WARNING, "[UltiTools-API] The settings page leaves out " + toggle.id()
                            + ", because its default value failed", broken);
                }
                continue;
            }
            Text name = Text.literal(FrameworkMessages.messages().render(toggle.name(), player));
            Arg[] args = {Arg.string("owner", toggle.ownerName()), Arg.text("name", name), Arg.text("state", state(on))};
            if (toggle.isFixed()) {
                set.add(Text.of(ManagerKeys.SETTINGS_FIXED, args));
            } else {
                entries.add(new Entry(toggle, name,
                        ToggleInput.of("toggle_" + entries.size(), Text.of(ManagerKeys.SETTINGS_LABEL, args), on)));
            }
        }
        Text title = Text.of(ManagerKeys.SETTINGS_TITLE);
        if (!entries.isEmpty()) {
            Form.Builder form = Form.builder(title).body(set).submit(Text.of(ManagerKeys.SETTINGS_SAVE));
            entries.forEach(entry -> form.input(entry.input));
            ui.get().show(player, form.build()).result().thenAccept(result -> {
                if (result instanceof UiResult.Completed<FormResponse> submitted) { save(player, entries, submitted.value()); }
            });
        } else if (set.isEmpty()) {
            send(player, ManagerKeys.SETTINGS_NONE);
        } else {
            ui.get().show(player, Notice.builder(title).body(set).build());
        }
    }

    /** Checks everything again, because the page can have been open for a long time. */
    private void save(Player player, List<Entry> entries, FormResponse response) {
        Map<String, Toggle> current = toggles.current();
        Map<String, Boolean> choices = new LinkedHashMap<>();
        List<Text> replies = new ArrayList<>();
        entries.forEach(entry -> {
            boolean on = response.get(entry.input);
            if (on == entry.input.initial()) { return; }
            Toggle toggle = current.get(entry.toggle.id());
            MessageKey refusal = refusal(toggle, player);
            if (refusal == null) { choices.put(toggle.id(), on); }
            replies.add(Text.of(refusal == null ? ManagerKeys.SETTINGS_SAVED : refusal,
                    Arg.text("name", entry.name), Arg.text("state", state(on))));
        });
        if (replies.isEmpty()) { replies.add(Text.of(ManagerKeys.SETTINGS_UNCHANGED)); }
        CompletableFuture<Void> stored = choices.isEmpty() ? CompletableFuture.completedFuture(null)
                : toggles.choose(player.getUniqueId(), choices);
        thenOnPlayer(player, stored, failure -> {
            if (failure == null) {
                replies.forEach(reply -> FrameworkMessages.messages().send(player, reply));
            } else {
                // PlayerData has logged the failure.
                send(player, ManagerKeys.SETTINGS_FAILED);
            }
        });
    }

    private static @Nullable MessageKey refusal(@Nullable Toggle toggle, Player player) {
        if (toggle == null) { return ManagerKeys.SETTINGS_REFUSED_GONE; }
        if (toggle.reason(player) == PlayerToggle.Reason.NO_PERMISSION) { return ManagerKeys.SETTINGS_REFUSED_PERMISSION; }
        return toggle.isFixed() ? ManagerKeys.SETTINGS_REFUSED_FIXED : null;
    }

    private static Text state(boolean on) {
        return Text.of(on ? ManagerKeys.SETTINGS_STATE_ON : ManagerKeys.SETTINGS_STATE_OFF);
    }

    private static void send(Player player, MessageKey key) { FrameworkMessages.messages().send(player, key); }

    private static void thenOnPlayer(Player player, CompletableFuture<Void> stored, Consumer<@Nullable Throwable> action) {
        stored.whenComplete((nothing, failure) -> {
            try {
                FrameworkScheduling.scheduler().entity(player).execute(() -> action.accept(failure));
            } catch (RejectedExecutionException | IllegalPluginAccessException gone) {
                Bukkit.getLogger().log(Level.FINE, "The player left or the server is stopping", gone);
            }
        });
    }
}
