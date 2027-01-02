package com.ultikits.ultitools.testkit.server;

import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/**
 * Every server member a test player depends on; packet handlers are listed in {@link ProbeClient}. Members
 * that differ between the supported versions are looked up with {@link #firstOf}, newest first. When another Paper
 * version is added, check this list first, then the behavior no lookup can check:
 * <ul>
 * <li>a tick runs the scheduler, then {@code processQueue}, then the connection phase that removes players;</li>
 * <li>player commands go through the server's own first-in, first-out executor;</li>
 * <li>packets still queued when a connection closes are dropped.</li>
 * </ul>
 * {@code TestPlayerServerIT} covers this, and CI fails if that test fails or is skipped. To ship one release without
 * {@code join}, remove {@code test-player} from both places in {@code maven-ci.yml} (the Maven goals and
 * {@code --require-executed}) and from {@code test_demo_server_workflow.py}, and say so in
 * that version's page under {@code compatibility/}.
 */
final class PaperInternals extends PaperReflection {
    static final String PACKETS = "net.minecraft.network.protocol.";
    private static final String CONNECTION = "net.minecraft.network.Connection";
    private static final String LOGIN = "initiateServerboundPlayConnection";
    private static final String SERVER = "net.minecraft.server.MinecraftServer";
    private static final String LISTENER = "net.minecraft.server.network.ServerConnectionListener";
    private static final String CHANNEL = "io.netty.channel.Channel";
    private static final String CONFIGURATION = PACKETS + "configuration.ConfigurationProtocols";
    private static final String GAME = PACKETS + "game.GameProtocols";
    private static final String INVENTORY = "net.minecraft.world.inventory.";
    private static final String COMMANDS = PACKETS + "game.ClientboundCommandsPacket";

    final Call minecraftServer = method("org.bukkit.craftbukkit.CraftServer", "getServer", 0);
    final Call connectionListener = method(SERVER, "getConnection", 0);
    final Call registryAccess = method(SERVER, "registryAccess", 0);
    final Call processQueue = field(SERVER, "processQueue");
    /** Handles the packets the server received before this call; the target is the server. */
    final Call processQueuedPackets = firstOf(this::packetQueue, this::packetsAmongTasks);
    final Call startMemoryChannel = method(LISTENER, "startMemoryChannel", 0);
    final Call connections = field(LISTENER, "connections");
    /** Paper 26.3 renamed the field. */
    final Call pendingConnections = firstOf(() -> field(LISTENER, "pendingConnections"), () -> field(LISTENER, "pending"));

    final Call connectToLocalServer = method(CONNECTION, "connectToLocalServer", 1);
    /** Takes the host, the port and the login listener. */
    final Call initiateLogin = firstOf(this::loginWithDetails, () -> method(CONNECTION, LOGIN, 3));
    final Call setupInbound = method(CONNECTION, "setupInboundProtocol", 2);
    final Call setupOutbound = method(CONNECTION, "setupOutboundProtocol", 1);
    final Call send = method(CONNECTION, "send", 1);
    final Call isConnected = method(CONNECTION, "isConnected", 0);
    final Call disconnectionDetails = method(CONNECTION, "getDisconnectionDetails", 0);
    final Call detailsReason = method("net.minecraft.network.DisconnectionDetails", "reason", 0);
    final Call channel = field(CONNECTION, "channel");
    final Call address = field(CONNECTION, "address");
    final Call packetCounter = field(CONNECTION, "allPacketCounts");
    final Call eventLoop = method(CHANNEL, "eventLoop", 0);
    final Call localAddress = method(CHANNEL, "localAddress", 0);
    final Call remoteAddress = method(CHANNEL, "remoteAddress", 0);
    final Call close = method(CHANNEL, "close", 0);

    final Call hello = constructor(PACKETS + "login.ServerboundHelloPacket", "String", "UUID");
    final Call loginAcknowledged = field(PACKETS + "login.ServerboundLoginAcknowledgedPacket", "INSTANCE");
    final Call configurationInbound = field(CONFIGURATION, "CLIENTBOUND");
    final Call configurationOutbound = field(CONFIGURATION, "SERVERBOUND");
    final Call offeredPacks = method(PACKETS + "configuration.ClientboundSelectKnownPacks", "knownPacks", 0);
    final Call selectPacks = constructor(PACKETS + "configuration.ServerboundSelectKnownPacks", "List");
    final Call configurationFinished = field(PACKETS + "configuration.ServerboundFinishConfigurationPacket", "INSTANCE");

    final Call registryBuffers = method("net.minecraft.network.RegistryFriendlyByteBuf", "decorator", 1);
    final Call gameInbound = field(GAME, "CLIENTBOUND_TEMPLATE");
    final Call gameOutbound = field(GAME, "SERVERBOUND_TEMPLATE");
    final Call bindInbound = method(PACKETS + "SimpleUnboundProtocol", "bind", 1);
    final Call bindOutbound = method(PACKETS + "UnboundProtocol", "bind", 2);
    final Class<?> gameContext = type(GAME + "$Context");

    final Call keepAliveId = method(PACKETS + "common.ClientboundKeepAlivePacket", "getId", 0);
    final Call keepAlive = constructor(PACKETS + "common.ServerboundKeepAlivePacket", "long");
    final Call playerLoaded = constructor(PACKETS + "game.ServerboundPlayerLoadedPacket");
    final Call loginDisconnectReason = method(PACKETS + "login.ClientboundLoginDisconnectPacket", "reason", 0);
    final Call disconnectReason = method(PACKETS + "common.ClientboundDisconnectPacket", "reason", 0);
    final Call plainText = method("net.minecraft.network.chat.Component", "getString", 0);

    final Call commandNodes = field(COMMANDS, "entries");
    final Call commandRoot = field(COMMANDS, "rootIndex");
    final Call commandChildren = method(COMMANDS + "$Entry", "children", 0);
    final Call commandNode = method(COMMANDS + "$Entry", "stub", 0);
    final Call commandLabel = method(COMMANDS + "$LiteralNodeStub", "id", 0);
    final Call runCommand = constructor(PACKETS + "game.ServerboundChatCommandPacket", "String");

    final Call askSuggestions = constructor(PACKETS + "game.ServerboundCommandSuggestionPacket", "int", "String");
    final Call suggestions = method(PACKETS + "game.ClientboundCommandSuggestionsPacket", "suggestions", 0);
    final Call suggestionText = method(PACKETS + "game.ClientboundCommandSuggestionsPacket$Entry", "text", 0);

    final Call screenId = method(PACKETS + "game.ClientboundOpenScreenPacket", "getContainerId", 0);
    final Call screenTitle = method(PACKETS + "game.ClientboundOpenScreenPacket", "getTitle", 0);
    final Call screenState = method(PACKETS + "game.ClientboundContainerSetContentPacket", "stateId", 0);
    /** Paper 26.1 renamed {@code ClickType}. */
    final Call clickScreen = firstOf(() -> clickPacket("ContainerInput"), () -> clickPacket("ClickType"));
    final Call pickup = firstOf(() -> field(INVENTORY + "ContainerInput", "PICKUP"), () -> field(INVENTORY + "ClickType", "PICKUP"));
    final Call emptyStack = field("net.minecraft.network.HashedStack", "EMPTY");
    final Call slotMap = constructor("it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap");

    PaperInternals(ClassLoader loader, String version) {
        super(loader, version);
    }

    /** The channel with this remote address; {@link ProbeJar} adds the class next to this one. */
    Object addressedChannel(Object channel, InetSocketAddress address) {
        try {
            // nosemgrep: java.lang.security.audit.unsafe-reflection.unsafe-reflection -- The name is a constant in the kit.
            return Class.forName(getClass().getPackageName() + ".AddressedChannel", true, getClass().getClassLoader())
                    .getConstructors()[0].newInstance(channel, address);
        } catch (ReflectiveOperationException | LinkageError failure) {
            throw new IllegalStateException("The test kit could not give a test player's connection an address", failure);
        }
    }

    private Call clickPacket(String clickType) {
        return constructor(PACKETS + "game.ServerboundContainerClickPacket",
                "int", "int", "short", "byte", clickType, "Int2ObjectMap", "HashedStack");
    }

    /** As of 26.4 the host and the port are one object. */
    private Call loginWithDetails() {
        Call details = method("net.minecraft.network.ServerConnectionDetails", "local", 1);
        Call login = method(CONNECTION, LOGIN, 2);
        return (connection, arguments) -> login.on(connection,
                details.on(null, InetSocketAddress.createUnresolved((String) arguments[0], (int) arguments[1])), arguments[2]);
    }

    /** As of 1.21.9 received packets have a queue of their own. */
    private Call packetQueue() {
        Call processor = method(SERVER, "packetProcessor", 0);
        Call process = method("net.minecraft.network.PacketProcessor", "processQueuedPackets", 0);
        return (server, arguments) -> process.on(processor.on(server));
    }

    /** Before that, packets wait among the server's first-in, first-out tasks: run those up to a marker. */
    private Call packetsAmongTasks() {
        Call schedule = method(SERVER, "scheduleOnMain", 1);
        Call runUntil = method(SERVER, "managedBlock", 1);
        return (server, arguments) -> {
            var reached = new AtomicBoolean();
            schedule.on(server, (Runnable) () -> reached.set(true));
            return runUntil.on(server, (BooleanSupplier) reached::get);
        };
    }
}
