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
    private static final long NETWORK_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(5);

    private final PaperInternals paper;
    private final String name;
    private final Object server;
    private final Object connection;
    private final Object serverSide;
    private volatile String phase = "login";
    private volatile String closeReason = "the connection was closed";
    private volatile List<String> commandLabels;
    private volatile String screen;
    private volatile int screenId;
    private volatile int screenState;

    ProbeClient(Server bukkit, String name) {
        this.name = name;
        paper = new PaperInternals(bukkit.getClass().getClassLoader(), bukkit.getVersion());
        Object game = listener("game.ClientGamePacketListener", Map.of(
                "handleLogin", packet -> send(paper.playerLoaded.on(null)),
                "handleKeepAlive", packet -> send(paper.keepAlive.on(null, paper.keepAliveId.on(packet))),
                "handleCommands", this::readCommands,
                "handleOpenScreen", this::openScreen,
                "handleContainerContent", packet -> screenState = (int) paper.screenState.on(packet),
                "handleContainerClose", packet -> screen = null,
                "handleDisconnect", packet -> closed(paper.disconnectReason.on(packet))));
        Object configuration = listener("configuration.ClientConfigurationPacketListener", Map.of(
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
        Object ownAddress = paper.localAddress.on(paper.channel.on(connection));
        serverSide = await("be accepted by the server", () -> Stream.of(paper.pendingConnections, paper.connections)
                .flatMap(candidates -> Stream.of(((Collection<?>) candidates.on(listener)).toArray()))
                .filter(candidate -> paper.address.on(candidate) != null
                        && ownAddress.equals(paper.remoteAddress.on(paper.channel.on(candidate))))
                .findFirst().orElse(null));
        // Login events expect an IP address, which an in-memory channel does not have.
        // nosemgrep: java_ssrf_rule-SSRF -- A label on the in-memory channel; nothing connects to it.
        paper.address.on(serverSide, new InetSocketAddress(InetAddress.getLoopbackAddress(), 1));
        paper.initiateLogin.on(connection, "localhost", 0, login);
        send(paper.hello.on(null, name, UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8))));
    }

    /** The connection state, a line break, then "-" or "+" and the plain title of the open screen. */
    String status(boolean online) {
        String state;
        // The client's side closes last, after it has read the reason.
        if (!(boolean) paper.isConnected.on(connection)) {
            state = "disconnected: " + closeReason.replaceAll("\\R", " ");
        } else if (online && commandLabels != null) {
            state = ProbeProtocol.PLAYER_READY;
        } else {
            state = "joining (" + phase + ")";
        }
        String title = screen;
        return state + "\n" + (title == null ? "-" : "+" + title);
    }

    /** Whether the command tree last sent to this client contains the root label. */
    boolean offers(String label) {
        List<String> labels = commandLabels;
        return labels != null && labels.contains(label);
    }

    /** Runs {@code afterwards} on the server thread once the server has run the command. */
    void command(String command, Runnable afterwards) {
        requireConnected();
        send(paper.runCommand.on(null, command));
        awaitReceived();
        // The network thread hands player commands to this same first-in, first-out executor.
        eventLoop(serverSide).execute(() -> ((Executor) server).execute(afterwards));
    }

    /** Returns after the server has handled the click, in the current tick. */
    void click(int slot) {
        requireConnected();
        if (screen == null) {
            throw new IllegalStateException(name + " has no open screen to click");
        }
        // Claiming no changed slots makes the server resend its own view after the click.
        send(paper.clickScreen.on(null, screenId, screenState, (short) slot, (byte) 0, paper.pickup.on(null),
                paper.slotMap.on(null), paper.emptyStack.on(null)));
        awaitReceived();
        // The server drops queued packets of a closed connection, so handle the click before anyone can leave.
        paper.processQueuedPackets.on(paper.packetProcessor.on(server));
    }

    /**
     * Closes the connection and waits until the server's side is closed too. Called from a scheduler task, this
     * precedes the connection phase of the same tick, in which Paper removes the player.
     */
    void leave() {
        closeReason = "the test disconnected this player";
        paper.close.on(paper.channel.on(connection));
        await("close its connection", () -> (boolean) paper.isConnected.on(serverSide) ? null : serverSide);
    }

    private void requireConnected() {
        if (!(boolean) paper.isConnected.on(connection) || !(boolean) paper.isConnected.on(serverSide)) {
            throw new IllegalStateException(name + " is disconnected: " + closeReason);
        }
    }

    private void send(Object packet) {
        paper.send.on(connection, packet);
    }

    /** Every packet sent before this call has reached the server's queues when it returns. */
    private void awaitReceived() {
        for (Object side : List.of(connection, serverSide)) {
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
        var roots = (int[]) paper.commandChildren.on(nodes.get((int) paper.commandRoot.on(packet)));
        commandLabels = IntStream.of(roots)
                .mapToObj(node -> (String) paper.commandLabel.on(paper.commandNode.on(nodes.get(node)))).toList();
    }

    private void openScreen(Object packet) {
        screenId = (int) paper.screenId.on(packet);
        screen = (String) paper.plainText.on(paper.screenTitle.on(packet));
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
