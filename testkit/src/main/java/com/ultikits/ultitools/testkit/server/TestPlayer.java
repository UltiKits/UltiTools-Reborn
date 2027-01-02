package com.ultikits.ultitools.testkit.server;

import org.jetbrains.annotations.ApiStatus;

import java.time.Duration;
import java.util.function.Predicate;

/**
 * A player that joined through {@link RealServer#join(String)}, which describes what it covers. Methods wait for the
 * server, so they can be called one after another without sleeping. Work that your code schedules for a later tick,
 * or runs asynchronously, may still be pending when they return. A player does not outlive the server: after
 * {@link RealServer#stop()} or {@link RealServer#kill()}, join again.
 *
 * @since 7.10.0
 */
@ApiStatus.Experimental
public final class TestPlayer {
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final Duration POLL_INTERVAL = Duration.ofMillis(100);

    private final RealServer server;
    private final String name;
    private final int launch;

    private TestPlayer(RealServer server, String name, int launch) {
        this.server = server;
        this.name = name;
        this.launch = launch;
    }

    static TestPlayer join(RealServer server, String name) {
        if (name == null || !name.matches("\\w{1,16}")) {
            throw ServerDiagnostic.CONFIGURATION.failure("A player name must be 1 to 16 letters, digits or underscores: " + name);
        }
        TestPlayer player = new TestPlayer(server, name, server.launch());
        server.playerOperation("join", name);
        Status last = player.await(status -> !status.state().startsWith("joining"));
        if (!last.state().equals(ProbeProtocol.PLAYER_READY)) {
            throw ServerDiagnostic.PLAYER.failure(name + " did not join: " + last.state() + "; log: " + server.consoleLog());
        }
        return player;
    }

    /**
     * Sends a command as this player and returns once the server has run it. An optional leading slash is accepted.
     * Replies sent to the player are not captured. Two server rules apply: a player who is not an operator is kicked
     * for spam after about ten commands in quick succession, so run {@code op} first; and the server may refuse
     * commands that need a signed chat message, such as {@code /msg}, which it reports as an error in its log.
     *
     * @throws IllegalStateException if the player is not connected
     */
    public void command(String command) {
        String line = RealServer.stripLeadingSlash(RealServer.requireText(command, "Player command").strip(), "Player command");
        run("command", line);
    }

    /**
     * Whether the command tree last sent to this player contains the case-sensitive root label, that is, whether its
     * client would suggest the command. Aliases and namespaced labels count. An optional leading slash is accepted.
     * The server sends a new tree asynchronously after a permission or registration change, so repeat this check
     * until it reports the change you expect.
     *
     * @throws IllegalStateException if the player is not connected
     */
    public boolean offersCommand(String label) {
        String root = RealServer.stripLeadingSlash(RealServer.requireText(label, "Command label"), "Command label");
        return Boolean.parseBoolean(run("offers", root));
    }

    /**
     * Waits up to 30 seconds until this player has a screen open whose plain-text title equals {@code title}. A screen
     * that is already open counts.
     *
     * @throws AssertionError if no such screen opens in time or the player is disconnected; names the screen that is open
     */
    public void awaitScreen(String title) {
        if (title == null) {
            throw ServerDiagnostic.CONFIGURATION.failure("The screen title must not be null.");
        }
        Status last = await(status -> title.equals(status.screen()) || !status.state().equals(ProbeProtocol.PLAYER_READY));
        if (!title.equals(last.screen())) {
            throw new AssertionError(ServerDiagnostic.SCREEN_NOT_OPEN.message(name + " has no screen titled '" + title
                    + "'. Open screen: " + (last.screen() == null ? "none" : "'" + last.screen() + "'")
                    + "; state: " + last.state() + "; log: " + server.consoleLog()));
        }
    }

    /** For the kit's own tests: requests completions for a command line without its slash. */
    void askSuggestions(String line) {
        run("complete", line);
    }

    /** For the kit's own tests: "-" until the server answers, then "+" and the suggestions, one per line. */
    String suggestions() {
        return run("suggestions", "");
    }

    /** For the kit's own tests; test players cannot read or answer a dialog. */
    int dialogsReceived() {
        return Integer.parseInt(run("dialogs", ""));
    }

    /**
     * Left-clicks a slot of the open screen and returns once the server has handled the click. The server ignores a
     * slot the screen does not have.
     *
     * @param slot the raw slot, as in {@code InventoryClickEvent#getRawSlot()}
     * @throws IllegalStateException if the player is not connected or has no open screen
     */
    public void click(int slot) {
        run("click", slot(slot));
    }

    /**
     * Left-clicks a slot like {@link #click(int)}, then disconnects this player so that the server handles the click
     * and removes the player in the same tick. Work the click defers, even with
     * {@code runTask}, runs after the player is gone. Calling {@code click} and {@link #disconnect()} separately
     * leaves in a later tick.
     *
     * @param slot the raw slot, as in {@code InventoryClickEvent#getRawSlot()}
     * @throws IllegalStateException if the player is not connected or has no open screen
     */
    public void clickAndDisconnect(int slot) {
        run("click-leave", slot(slot));
    }

    /**
     * Closes this player's connection and returns once the server has removed the player. Does nothing if it is
     * already disconnected, also because the server stopped since. The name can then join again.
     */
    public void disconnect() {
        if (joinedThisLaunch() && !server.hasExited()) {
            server.playerOperation("leave", name);
        }
    }

    /** The same name may have joined again after a restart; an old handle must not act on that player. */
    private boolean joinedThisLaunch() {
        return server.launch() == launch;
    }

    private static String slot(int slot) {
        if (slot < 0 || slot > Short.MAX_VALUE) {
            throw ServerDiagnostic.CONFIGURATION.failure("A raw slot must be between 0 and " + Short.MAX_VALUE + ": " + slot);
        }
        return Integer.toString(slot);
    }

    private String run(String operation, String operand) {
        requireJoinedThisLaunch();
        return server.playerOperation(operation, name + "\n" + operand);
    }

    private void requireJoinedThisLaunch() {
        if (!joinedThisLaunch()) {
            throw ServerDiagnostic.PLAYER.failure(name + " joined before the server stopped. Join again after start().");
        }
    }

    /** Returns the first matching status, or the last one when time runs out. */
    private Status await(Predicate<Status> expected) {
        requireJoinedThisLaunch();
        long start = System.nanoTime();
        while (true) {
            Status status = Status.parse(server.playerOperation("status", name));
            if (expected.test(status) || System.nanoTime() - start >= TIMEOUT.toNanos()) {
                return status;
            }
            try {
                Thread.sleep(POLL_INTERVAL);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw ServerDiagnostic.INTERRUPTED.failure("Interrupted while waiting for player " + name + ".", interrupted);
            }
        }
    }

    /** {@code screen} is null when none is open. A screen that was open when the player left does not count. */
    private record Status(String state, String screen) {
        static Status parse(String reply) {
            String[] parts = reply.split("\n", 2);
            return new Status(parts[0], reply.startsWith(ProbeProtocol.PLAYER_READY + "\n+") ? parts[1].substring(1) : null);
        }
    }
}
