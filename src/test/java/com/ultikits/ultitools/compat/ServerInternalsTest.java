package com.ultikits.ultitools.compat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.CommandSourceStackSuggestionContext;
import java.util.function.UnaryOperator;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("What the framework reads from the server itself, in the shape before 26.4 and from 26.4")
class ServerInternalsTest {

    private final CommandSender sender = mock(CommandSender.class);
    private final CommandSourceStack source = Platform.source(sender);

    @AfterEach
    void tearDown() {
        CommandSourceStackSuggestionContext.conversion = UnaryOperator.identity();
    }

    @Test
    @DisplayName("the restart script comes from spigot.yml where the server still has it")
    void restartScriptFromSpigot() throws Exception {
        var spigot = new SpigotWithSettings();
        assertThat(ServerInternals.restartScript(SpigotWithSettings.class, spigot, "./start.sh")).isEqualTo("./start.sh");
        spigot.settings.set("settings.restart-script", "./mine.sh");
        assertThat(ServerInternals.restartScript(SpigotWithSettings.class, spigot, "./start.sh")).isEqualTo("./mine.sh");
    }

    @Test
    @DisplayName("the restart script comes from Paper's settings once spigot.yml is gone")
    void restartScriptFromPaper() throws Exception {
        assertThat(ServerInternals.restartScript(Object.class, new Object(), "./start.sh")).isEqualTo("./from-paper.sh");
    }

    @Test
    @DisplayName("a command line is read with the one tree of the server")
    void oneTree() throws Exception {
        ParseResults<Object> read = ServerInternals.commandParser(new OneTree(), sender, source).apply("home");
        assertThat(read.getContext().getSource()).isSameAs(source);
        assertThat(read.getContext().getNodes()).hasSize(1);
    }

    @Test
    @DisplayName("a command line is read with the second tree, for the source it completes for")
    void treeForCompletions() throws Exception {
        CommandSourceStackSuggestionContext.conversion = Completing::new;
        ParseResults<Object> read = ServerInternals.commandParser(new TwoTrees(), sender, source).apply("home");
        assertThat(read.getContext().getSource()).isEqualTo(new Completing(source));
        assertThat(read.getContext().getNodes()).hasSize(1);
    }

    @Test
    @DisplayName("a server with neither tree is reported, not guessed at")
    void unknownServer() {
        assertThatThrownBy(() -> ServerInternals.commandParser(new Object(), sender, source))
                .isInstanceOf(NoSuchMethodException.class);
    }

    /** What the server makes of a source for completions. */
    public record Completing(Object source) { }

    public static final class SpigotWithSettings {
        private final YamlConfiguration settings = new YamlConfiguration();

        public YamlConfiguration getConfig() {
            return settings;
        }
    }

    public static final class OneTree {
        public CommandDispatcher<Object> getDispatcher() {
            return tree();
        }
    }

    public static final class TwoTrees {
        public CompletionTree suggestionBox() {
            return new CompletionTree();
        }
    }

    public static final class CompletionTree {
        public Parsed parse(String line, Object context) {
            return new Parsed(tree().parse(line, context));
        }
    }

    public record Parsed(ParseResults<Object> parseResults) { }

    private static CommandDispatcher<Object> tree() {
        var tree = new CommandDispatcher<Object>();
        tree.register(LiteralArgumentBuilder.literal("home"));
        return tree;
    }
}
