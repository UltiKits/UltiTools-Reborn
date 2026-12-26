package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.ultikits.testfixtures.livereplacement.ModuleCopy;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.command.engine.CommandTestSupport;
import com.ultikits.ultitools.command.engine.RecordingCommands;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

/**
 * Replaces a running module through {@link PluginManager#register(UltiToolsPlugin)} with a copy from
 * another class loader, over the real command engine (#1961).
 */
class LiveModuleReplacementTest extends LiveReplacementTestBase {
    private static final String MODULE_PACKAGE = "com.ultikits.testfixtures.livereplacement.module.";
    private static final Predicate<ModuleCopy> STARTS = copy -> true;

    private RecordingCommands commands;

    private UltiToolsPlugin copy(String version, Predicate<ModuleCopy> start) throws Exception {
        return copy(version, start, stopped -> { /* Nothing to save. */ });
    }

    private UltiToolsPlugin copy(String version, Predicate<ModuleCopy> start, Consumer<ModuleCopy> stop)
            throws Exception {
        return (UltiToolsPlugin) newLoader(MODULE_PACKAGE).loadClass(MODULE_PACKAGE + "StockModule")
                .getDeclaredConstructor(String.class, String.class, Predicate.class, Consumer.class)
                .newInstance(folder.toString(), version, start, stop);
    }

    /** The version that answers the command and its alias right now, or "none". */
    private String answeringVersion() {
        Set<String> answers = new LinkedHashSet<>();
        for (String label : List.of("livestock", "ls")) {
            var sender = mock(CommandSender.class);
            try {
                commands.getDispatcher().execute(label + " version", CommandTestSupport.source(sender));
                var reply = ArgumentCaptor.forClass(String.class);
                verify(sender).sendMessage(reply.capture());
                answers.add(reply.getValue());
            } catch (CommandSyntaxException unknown) {
                answers.add("none");
            }
        }
        return String.join(" and ", answers);
    }

    private UltiToolsPlugin runningCopyWithDeliveredCommands() throws Exception {
        var running = copy("1.0.0", STARTS);
        assertThat(plugins.register(running)).isTrue();
        commands = lifecycle.fire();
        assertThat(answeringVersion()).isEqualTo("1.0.0");
        return running;
    }

    @Test
    void aHandRegisteredCommandMovesToTheNewCopy() throws Exception {
        runningCopyWithDeliveredCommands();
        List<String> whileStarting = new ArrayList<>();
        var newer = copy("2.0.0", copy -> whileStarting.add(answeringVersion()));

        assertThat(plugins.register(newer)).isTrue();

        assertThat(whileStarting).as("the running copy answers until the new one has started").containsExactly("1.0.0");
        assertThat(answeringVersion()).isEqualTo("2.0.0");
        assertThat(framework.getCommandManager().getPluginByLabel("ls")).isSameAs(newer);
        plugins.unregister(newer);
        assertThat(answeringVersion()).isEqualTo("none");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aCopyThatFailsToStartLeavesTheCommandWithTheRunningOne(boolean throwing) throws Exception {
        var older = runningCopyWithDeliveredCommands();
        List<String> whileStarting = new ArrayList<>();

        assertThat(plugins.register(copy("2.0.0", copy -> {
            whileStarting.add(answeringVersion());
            if (throwing) {
                throw new IllegalStateException("does not start");
            }
            return false;
        }))).isFalse();

        assertThat(whileStarting).containsExactly("1.0.0");
        assertThat(answeringVersion()).isEqualTo("1.0.0");
        assertThat(framework.getCommandManager().getPluginByLabel("ls")).isSameAs(older);
        assertThat(plugins.register(copy("3.0.0", STARTS))).isTrue();
        assertThat(answeringVersion()).as("a later attempt still takes over").isEqualTo("3.0.0");
    }

    /** A regression guard, not a fix: the old copy saves everything it holds when it is unloaded. */
    @Test
    void aSaveByTheUnloadedCopyDoesNotUndoWhatTheNewOneStoredAsJson() throws Exception {
        assertThat(plugins.register(copy("1.0.0", copy -> {
            copy.store(2);
            return true;
        }))).isTrue();
        restart();
        assertThat(plugins.register(copy("1.0.0", STARTS, copy -> copy.store(copy.amount())))).isTrue();
        var newer = copy("2.0.0", copy -> {
            assertThat(copy.amount()).isEqualTo(2);
            copy.store(10);
            return true;
        });

        assertThat(plugins.register(newer)).isTrue();

        assertThat(((ModuleCopy) newer).amount()).isEqualTo(10);
        restart();
        var restarted = copy("2.0.0", STARTS);
        assertThat(plugins.register(restarted)).isTrue();
        assertThat(((ModuleCopy) restarted).amount()).isEqualTo(10);
    }
}
