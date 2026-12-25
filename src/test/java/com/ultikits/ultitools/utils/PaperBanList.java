package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonIOException;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.bukkit.BanEntry;
import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.ban.ProfileBanList;
import org.bukkit.entity.Player;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.profile.PlayerProfileMock;

/**
 * The server's player ban list as Paper 26.3 keeps it, which MockBukkit's does not model: a map in memory that is
 * written whole to a file by every change, where a failed write is only logged and the change stays in memory. The
 * write has no lock of its own, so every change must come from the main thread.
 */
final class PaperBanList {

    private final Map<UUID, BanEntry<PlayerProfile>> bans = new ConcurrentHashMap<>();
    private final Path file;
    private final ProfileBanList list = mock(ProfileBanList.class);
    /** How a write fails; the change has been made in memory by then, as in Paper. */
    enum FailedWrite {
        /** The file keeps what it holds; Paper logs it. */
        READ_ONLY,
        /** The file was emptied and nothing fitted; it shows when the file is closed, and Paper logs it. */
        DISK_FULL_SMALL_FILE,
        /** The file is cut short; it shows while Gson still writes, whose own exception Paper lets through. */
        DISK_FULL_LARGE_FILE
    }

    /** While set, every write of the file fails that way. */
    FailedWrite failure;

    PaperBanList(Path file) {
        this.file = file;
        doAnswer(call -> new LinkedHashSet<>(bans.values())).when(list).getEntries();
        doAnswer(call -> {
            // Paper answers with the profile it was asked with, not the recorded name.
            PlayerProfile target = call.getArgument(0);
            BanEntry<PlayerProfile> kept = bans.get(target.getId());
            return kept == null ? null : entry(target.getId(), target.getName(), kept.getReason(), kept.getSource(),
                    kept.getCreated(), kept.getExpiration());
        }).when(list).getBanEntry(any(PlayerProfile.class));
        doAnswer(call -> {
            PlayerProfile target = call.getArgument(0);
            return put(target.getId(), target.getName(), call.getArgument(1), call.getArgument(3), new Date(),
                    call.getArgument(2));
        }).when(list).addBan(any(PlayerProfile.class), any(), (Date) any(), any());
        doAnswer(call -> {
            bans.remove(((PlayerProfile) call.getArgument(0)).getId());
            save();
            return null;
        }).when(list).pardon(any(PlayerProfile.class));
    }

    /** Records a ban as the game's own command would. */
    BanEntry<PlayerProfile> put(UUID id, String name, String reason, String source, Date created, Date expires) {
        BanEntry<PlayerProfile> entry = entry(id, name, reason, source, created, expires);
        bans.put(id, entry);
        save();
        return entry;
    }

    private BanEntry<PlayerProfile> entry(UUID id, String name, String reason, String source, Date created,
                                          Date expires) {
        BanEntry<PlayerProfile> entry = ServerBanTest.entry(id, name, reason, source, created, expires);
        if (refused(name)) {
            when(entry.getBanTarget()).thenThrow(new IllegalArgumentException("invalid characters: " + name));
        }
        doAnswer(call -> {
            bans.put(id, entry);
            save();
            return null;
        }).when(entry).save();
        return entry;
    }

    /** The names Paper builds no profile for: over 16 characters, or outside printable ASCII. */
    private static boolean refused(String name) {
        return name != null && (name.length() > 16 || name.chars().anyMatch(c -> c <= 32 || c >= 127));
    }

    BanEntry<PlayerProfile> get(UUID id) {
        return bans.get(id);
    }

    int size() {
        return bans.size();
    }

    private void save() {
        assertThat(Bukkit.isPrimaryThread()).as("the ban list is changed on the main thread").isTrue();
        if (failure == FailedWrite.READ_ONLY) {
            return;
        }
        JsonArray all = new JsonArray();
        bans.forEach((id, entry) -> {
            JsonObject item = new JsonObject();
            item.addProperty("uuid", id.toString());
            item.addProperty("name", entry.getTarget());
            if (entry.getCreated() != null) {
                item.addProperty("created", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT)
                        .format(entry.getCreated()));
            }
            item.addProperty("source", entry.getSource());
            item.addProperty("reason", entry.getReason());
            all.add(item);
        });
        try {
            Files.createDirectories(file.getParent());
            String text = new GsonBuilder().setPrettyPrinting().create().toJson(all);
            if (failure == FailedWrite.DISK_FULL_SMALL_FILE) {
                text = "";
            } else if (failure == FailedWrite.DISK_FULL_LARGE_FILE) {
                text = text.substring(0, text.length() - 1);
            }
            Files.writeString(file, text);
            if (failure == FailedWrite.DISK_FULL_LARGE_FILE) {
                throw new JsonIOException(new IOException("No space left on device"));
            }
        } catch (IOException failure) {
            throw new AssertionError(failure);
        }
    }

    /** A server that answers with a {@link PaperBanList}. */
    static final class Server extends ServerMock {
        PaperBanList bans;
        /** The server's user cache: the last name of players who joined. */
        final Map<UUID, String> knownNames = new HashMap<>();
        /** MockBukkit asks for a profile while a player joins, where Paper uses the unchecked one from the login. */
        boolean joining;

        @Override
        public PlayerProfileMock createProfile(UUID id) {
            return createProfile(id, null);
        }

        /** As Paper: an online player's own profile, unchecked; otherwise a checked name. */
        @Override
        public PlayerProfileMock createProfile(UUID id, String name) {
            Player player = id == null ? null : getPlayer(id);
            if (player == null && !joining && refused(name)) {
                throw new IllegalArgumentException("The name of the profile contains invalid characters: " + name);
            }
            return new Profile(player == null ? name : player.getName(), id);
        }

        @Override
        public Set<OfflinePlayer> getBannedPlayers() {
            return bans.bans.keySet().stream().map(id -> {
                OfflinePlayer banned = mock(OfflinePlayer.class);
                when(banned.getUniqueId()).thenReturn(id);
                return banned;
            }).collect(Collectors.toSet());
        }

        private final class Profile extends PlayerProfileMock {
            private String completed;

            Profile(String name, UUID id) {
                super(name, id);
                completed = name;
            }

            @Override
            public String getName() {
                return completed;
            }

            /** Paper takes a cached name as it is, without checking it. */
            @Override
            public boolean completeFromCache() {
                completed = completed == null ? knownNames.get(getId()) : completed;
                return completed != null;
            }
        }

        @Override
        @SuppressWarnings("rawtypes")
        public BanList getBanList(BanList.Type type) {
            return type == BanList.Type.PROFILE ? bans.list : super.getBanList(type);
        }
    }
}
