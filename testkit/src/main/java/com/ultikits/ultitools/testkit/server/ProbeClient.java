package com.ultikits.ultitools.testkit.server;

import org.bukkit.Server;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * The client side of a test player, inside the Paper process. It joins through the server's own in-memory channel,
 * so login, commands, clicks and disconnects are encoded, decoded and handled like a network client's. Methods are
 * called on the server thread; packet handlers run on a network thread. {@link ProbePlugin} loads this class only
 * when a test asks for a player.
 */
final class ProbeClient {
    private static final String NO_SCREEN = "-";
    private static final long NETWORK_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(5);

    private final PaperInternals paper;
    private final String name;
    private final Object server;
    private final Object connection;
    private final Object serverSide;
    private volatile String phase = "login";
    /** Why this side closed, or {@code null} while it has read no reason; see {@link #closeReason()}. */
    private volatile String closeReason;
    private volatile List<String> commandLabels;
    private volatile String screen = NO_SCREEN;
    private volatile int screenId;
    private volatile int screenState;
    private volatile int dialogs;
    /** What the server suggested for the last request, or null until it answers. */
    private volatile List<String> suggestions;

    ProbeClient(Server bukkit, String name) {
        this.name = name;
        paper = new PaperInternals(bukkit.getClass().getClassLoader(), bukkit.getVersion());
        Object game = listener("game.ClientGamePacketListener", Map.ofEntries(
                Map.entry("handleLogin", packet -> send(paper.playerLoaded.on(null))),
                Map.entry("handleKeepAlive", this::answerKeepAlive),
                Map.entry("handleCommands", this::readCommands),
                Map.entry("handleCommandSuggestions", this::readSuggestions),
                Map.entry("handleOpenScreen", this::openScreen),
                Map.entry("handleContainerContent", packet -> screenState = (int) paper.screenState.on(packet)),
                Map.entry("handleContainerClose", packet -> screen = NO_SCREEN),
                Map.entry("handleShowDialog", packet -> dialogs++),
                Map.entry("handleDisconnect", packet -> closed(paper.disconnectReason.on(packet)))));
        Object configuration = listener("configuration.ClientConfigurationPacketListener", Map.of(
                // A slow join lasts longer than the server's interval. An unanswered check makes the next answer fail.
                "handleKeepAlive", this::answerKeepAlive,
                "handleSelectKnownPacks", packet -> send(paper.selectPacks.on(null, paper.offeredPacks.on(packet))),
                "handleConfigurationFinished", packet -> startPlaying(game),
                "handleDisconnect", packet -> closed(paper.disconnectReason.on(packet))));
        Object login = listener("login.ClientLoginPacketListener", Map.of(
                "handleLoginFinished", packet -> startConfiguration(configuration),
                "handleDisconnect", packet -> closed(paper.loginDisconnectReason.on(packet))));
        paper.requireAll();

        server = paper.minecraftServer.on(bukkit);
        Object listener = paper.connectionListener.on(server);
        connection = paper.connectToLocalServer.on(null, paper.startMemoryChannel.on(listener));
        // The network thread sets the address last. Packets sent earlier wait in a queue that nothing flushes here.
        await("open its connection", () -> paper.address.on(connection));
        // Paper limits packets received from players; this client uses the same class to receive the server's.
        paper.packetCounter.on(connection, (Object) null);
        serverSide = await("be accepted by the server", () -> Stream.of(paper.pendingConnections, paper.connections)
                .flatMap(candidates -> Stream.of(((Collection<?>) candidates.on(listener)).toArray()))
                .filter(candidate -> paper.address.on(candidate) != null && paper.remoteAddress.on(paper.channel.on(candidate))
                        .equals(paper.localAddress.on(paper.channel.on(connection))))
                .findFirst().orElse(null));
        // Login events expect an IP address, which an in-memory channel does not have.
        // nosemgrep: java_ssrf_rule-SSRF -- A label on the in-memory channel; nothing connects to it.
        var address = new InetSocketAddress(InetAddress.getLoopbackAddress(), 1);
        paper.address.on(serverSide, address);
        if (readsChannelAddress(bukkit.getMinecraftVersion())) {
            paper.channel.on(serverSide, paper.addressedChannel(paper.channel.on(serverSide), address));
        }
        paper.initiateLogin.on(connection, "localhost", 0, login);
        send(paper.hello.on(null, name, UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8))));
    }

    /** Paper before 26.3 also reads the address of the channel itself, with the same expectation. */
    static boolean readsChannelAddress(String minecraft) {
        return minecraft.matches("(1|26\\.[12])(\\..*)?");
    }

    /** The connection state, a line break, then "-" or "+" and the plain title of the open screen. */
    String status(boolean online) {
        if (online) {
            // The server may just have closed a screen or this connection.
            awaitDelivered();
        }
        String state = online && commandLabels != null ? ProbeProtocol.PLAYER_READY : "joining (" + phase + ")";
        if (!(boolean) paper.isConnected.on(connection)) {
            state = "disconnected: " + closeReason().replaceAll("\\R", " ");
        }
        return state + "\n" + screen;
    }

    /** Whether the command tree last sent to this client contains the root label. Join waits for the first tree. */
    boolean offers(String label) {
        requireConnected();
        return commandLabels.contains(label);
    }

    /** How many dialogs this client received. */
    int dialogs() {
        requireConnected();
        return dialogs;
    }

    /** Asks the server to complete the command line, as a client does while its player types. */
    void askSuggestions(String line) {
        requireConnected();
        suggestions = null;
        send(paper.askSuggestions.on(null, 0, line));
    }

    /** "-" until the server answers, then "+" and the suggestions, one per line. */
    String suggestions() {
        requireConnected();
        List<String> answer = suggestions;
        return answer == null ? "-" : "+" + String.join("\n", answer);
    }

    /** Runs the action on the server thread between this tick's scheduler tasks and its connection phase. */
    @SuppressWarnings("unchecked")
    void afterScheduler(Runnable action) {
        ((Queue<Runnable>) paper.processQueue.on(server)).add(action);
    }

    /** Runs {@code afterwards} on the server thread once the server has run the command. */
    void command(String command, Runnable afterwards) {
        requireConnected();
        send(paper.runCommand.on(null, command));
        awaitDelivered();
        // The network thread hands player commands to this same first-in, first-out executor.
        eventLoop(serverSide).execute(() -> ((Executor) server).execute(afterwards));
    }

    /** Returns after the server has handled the click, in the current tick. */
    void click(int slot) {
        requireConnected();
        if (screen.equals(NO_SCREEN)) {
            throw new IllegalStateException(name + " has no open screen to click");
        }
        // Claiming no changed slots makes the server resend its own view after the click.
        send(paper.clickScreen.on(null, screenId, screenState, (short) slot, (byte) 0, paper.pickup.on(null),
                paper.slotMap.on(null), paper.emptyStack.on(null)));
        awaitDelivered();
        // The server drops queued packets of a closed connection, so handle the click before anyone can leave.
        paper.processQueuedPackets.on(server);
    }

    /**
     * Closes the connection and waits until the server's side is closed too. Paper removes the player in the next
     * connection phase, which comes after the scheduler tasks of a tick.
     */
    void leave() {
        awaitDelivered();
        closeReason = "the test disconnected this player";
        paper.close.on(paper.channel.on(connection));
        await("close its connection", () -> (boolean) paper.isConnected.on(serverSide) ? null : serverSide);
    }

    private void requireConnected() {
        awaitDelivered();
        if (!(boolean) paper.isConnected.on(connection) || !(boolean) paper.isConnected.on(serverSide)) {
            throw new IllegalStateException(name + " is disconnected: " + closeReason());
        }
    }

    /**
     * The in-memory channel drops the server's last packet, the one with the reason, if this side is writing when the
     * server closes. The server's connection keeps the reason too. For a kick, its network thread stores it just after it
     * closed the channel, so it is there once that thread has finished its queued work. That does not hold for a player
     * refused in {@code AsyncPlayerPreLoginEvent}, whose reason the login thread stores; this side writes nothing at that
     * stage, so the packet is not dropped. If this side closed by itself, for example because it could not decode a
     * packet, only its own connection has the reason.
     */
    private String closeReason() {
        if (closeReason == null) {
            awaitDelivered();
        }
        if (closeReason != null) {
            return closeReason;
        }
        Object details = paper.disconnectionDetails.on(serverSide);
        if (details == null) {
            details = paper.disconnectionDetails.on(connection);
        }
        return details == null ? "the connection was closed" : (String) paper.plainText.on(paper.detailsReason.on(details));
    }

    private void send(Object packet) {
        paper.send.on(connection, packet);
    }

    /** When this returns, every packet either side sent before has reached the other. */
    private void awaitDelivered() {
        for (Object side : List.of(connection, serverSide, connection)) {
            try {
                eventLoop(side).submit(() -> { }).get(NETWORK_TIMEOUT_NANOS, TimeUnit.NANOSECONDS);
            } catch (InterruptedException | ExecutionException | TimeoutException failure) {
                throw new IllegalStateException("The network threads did not process a packet of " + name, failure);
            }
        }
    }

    private ExecutorService eventLoop(Object side) {
        return (ExecutorService) paper.eventLoop.on(paper.channel.on(side));
    }

    private Object await(String action, Supplier<Object> source) {
        long start = System.nanoTime();
        while (System.nanoTime() - start < NETWORK_TIMEOUT_NANOS) {
            Object value = source.get();
            if (value != null) {
                return value;
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
        }
        throw new IllegalStateException(name + " did not " + action + " within 5 seconds");
    }

    private void startConfiguration(Object listener) {
        phase = "configuration";
        paper.setupInbound.on(connection, paper.configurationInbound.on(null), listener);
        send(paper.loginAcknowledged.on(null));
        paper.setupOutbound.on(connection, paper.configurationOutbound.on(null));
    }

    private void answerKeepAlive(Object packet) {
        send(paper.keepAlive.on(null, paper.keepAliveId.on(packet)));
    }

    private void startPlaying(Object listener) {
        phase = "play";
        Object buffers = paper.registryBuffers.on(null, paper.registryAccess.on(server));
        Object context = Proxy.newProxyInstance(paper.gameContext.getClassLoader(), new Class<?>[]{paper.gameContext},
                (proxy, method, arguments) -> false);
        paper.setupInbound.on(connection, paper.bindInbound.on(paper.gameInbound.on(null), buffers), listener);
        send(paper.configurationFinished.on(null));
        paper.setupOutbound.on(connection, paper.bindOutbound.on(paper.gameOutbound.on(null), buffers, context));
    }

    private void readCommands(Object packet) {
        var nodes = (List<?>) paper.commandNodes.on(packet);
        commandLabels = IntStream.of((int[]) paper.commandChildren.on(nodes.get((int) paper.commandRoot.on(packet))))
                .mapToObj(node -> (String) paper.commandLabel.on(paper.commandNode.on(nodes.get(node)))).toList();
    }

    private void readSuggestions(Object packet) {
        suggestions = ((List<?>) paper.suggestions.on(packet)).stream()
                .map(entry -> (String) paper.suggestionText.on(entry)).toList();
    }

    private void openScreen(Object packet) {
        screenId = (int) paper.screenId.on(packet);
        screen = "+" + paper.plainText.on(paper.screenTitle.on(packet));
    }

    private void closed(Object reason) {
        closeReason = (String) paper.plainText.on(reason);
    }

    /** Packets without a handler are ignored, so ones added by a Paper update need no change here. */
    private Object listener(String type, Map<String, Consumer<Object>> handlers) {
        Class<?> listener = paper.type(PaperInternals.PACKETS + type);
        handlers.keySet().stream().sorted().forEach(handler -> paper.method(PaperInternals.PACKETS + type, handler, 1));
        if (listener == null) {
            return null;
        }
        InvocationHandler dispatch = (proxy, method, arguments) -> {
            if (method.getDeclaringClass() == Object.class) {
                return method.invoke(type, arguments);
            }
            if (method.isDefault()) {
                return InvocationHandler.invokeDefault(proxy, method, arguments);
            }
            var handler = handlers.get(method.getName());
            if (handler != null) {
                try {
                    handler.accept(arguments[0]);
                } catch (RuntimeException failure) {
                    closeReason = failure.toString();
                    throw failure;
                }
            }
            // The only abstract method with a result is isAcceptingMessages().
            return method.getReturnType() == boolean.class ? true : null;
        };
        return Proxy.newProxyInstance(listener.getClassLoader(), new Class<?>[]{listener}, dispatch);
    }
}
