package com.ultikits.ultitools.abstracts;

import static org.assertj.core.api.Assertions.assertThat;

import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.config.ConfigOwnerStubs;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ConfigShortUuidTest {
    @TempDir Path directory;
    private static final UUID FULL = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");

    public static class Players extends AbstractConfigEntity {
        @ConfigEntry UUID owner = new UUID(0, 0);
        @ConfigEntry List<UUID> friends = List.of();
        @ConfigEntry Map<UUID, String> names = Map.of();
        public Players() { super("s.yml"); }
    }

    @ParameterizedTest
    @ValueSource(strings = {"1-2-3-4-5", "069a79f4-44e9-4726-a5be-fca90e38aaf"})
    void rejectsIncompleteGroupsAtStartAndReload(String typed) throws IOException {
        Path file = directory.resolve("s.yml");
        String invalid = "owner: " + typed + "\nfriends: [" + typed + ", " + FULL + "]\nnames: {" + typed + ": skip, " + FULL + ": keep}\n";
        Files.writeString(file, invalid);
        Players players = new Players();
        players.initForOwner(ConfigOwnerStubs.plugin(new Object(), "Shop", directory), false);
        checkFallbacks(players);
        Files.writeString(file, "owner: " + FULL.toString().toUpperCase(java.util.Locale.ROOT) + "\nfriends: []\nnames: {}\n");
        players.reload();
        assertThat(players.owner).isEqualTo(FULL);
        assertThat(players.loadWarnings()).isEmpty();
        Files.writeString(file, invalid);
        players.reload();
        checkFallbacks(players);
    }

    private static void checkFallbacks(Players players) {
        assertThat(players.owner).isEqualTo(new UUID(0, 0));
        assertThat(players.friends).containsExactly(FULL);
        assertThat(players.names).isEqualTo(Map.of(FULL, "keep"));
        assertThat(players.loadWarnings()).hasSize(3).allSatisfy(line -> assertThat(line).contains("Invalid UUID text"));
    }
}
