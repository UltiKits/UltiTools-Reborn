package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.FrameworkConfigFile;
import com.ultikits.ultitools.compat.ScopedValue;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.internal.FrameworkKeys;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.ui.CloseCause;
import com.ultikits.ultitools.ui.UiSession;
import com.ultikits.ultitools.ui.dialog.DialogModel;
import com.ultikits.ultitools.ui.dialog.DialogPresenter;
import com.ultikits.ultitools.ui.dialog.DialogTextLimit;
import com.ultikits.ultitools.ui.dialog.DialogTicket;
import com.ultikits.ultitools.ui.dialog.PaperDialogPresenter;
import com.ultikits.ultitools.ui.layout.Theme;
import com.ultikits.ultitools.ui.layout.BuildScope;
import java.util.function.Supplier;
import io.papermc.paper.event.player.PlayerClientLoadedWorldEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.event.server.ServerLoadEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** Main-thread only. A status belongs to a particular connection, even across rapid reconnects. */
@ApiStatus.Internal
public final class PanelDelivery implements DialogPresenter, Listener, AutoCloseable {
    private enum State { CANDIDATE, WAITING, LOADED, STOPPED }
    private static final int LIMIT = 3;
    private final Map<Player, State> connections = new IdentityHashMap<>();
    private final Set<UUID> failedDownloads = new HashSet<>();
    private final Set<String> warnings = new HashSet<>();
    private final PackPrompts prompts = new PackPrompts();
    private final Set<String> layoutWarnings = new HashSet<>();
    private final Set<String> iconWarnings = new HashSet<>();

    private record Render(PanelDelivery delivery, String owner) {}
    private static final ScopedValue<Render> RENDER = ScopedValue.newInstance();

    /** Bind diagnostics only for the synchronous render, including nested component and window icons. */
    @ApiStatus.Internal
    public static <T> T renderFor(DialogPresenter presenter, String owner, Supplier<T> render) {
        if (!(presenter instanceof PanelDelivery delivery)) return render.get();
        return ScopedValue.where(RENDER,new Render(delivery,owner)).call(render::get);
    }

    // A navigation click may encode a page after the original render scope has closed.
    static <T> IntFunction<T> scopedPages(IntFunction<T> draw) {
        if (!RENDER.isBound()) return draw;
        var current = RENDER.get();
        return index -> ScopedValue.where(RENDER,current).call(() -> draw.apply(index));
    }

    static void substituted(String item, String texture) {
        if (!RENDER.isBound()) return;
        var current = RENDER.get();
        var panels = current.delivery();
        if (panels.iconWarnings.add(item))
            panels.warn.accept("Using substitute sprite " + texture + " for " + item + " in " + current.owner() + ".");
    }

    final ImageDelivery images = new ImageDelivery();
    private final Path marker;
    private final String version;
    private final Consumer<String> warn;
    private Runnable announceFirstUse = () -> {};
    private final DialogPresenter plain;
    private final Function<PanelTheme, PanelPresenter> renderer;
    private final byte[] hash;
    final PackRoutes routes;
    final ControlDelivery controls = new ControlDelivery();
    private final PanelMotion motion = new PanelMotion();
    private final Runnable warmup;
    private Thread worker;
    private PanelSettings settings;
    private PanelPresenter panel;
    private boolean used;
    private boolean started;
    private int downloadFailures;
    private int drawFailures;

    public boolean curves(Player player) { return controls.ready(player); }

    public Runnable controls(Player player, int band) { return controls.open(player, band, this::once); }

    public ImageRegistry imageRegistry() { return images.registry; }
    public ImageFrame imageFrame(Player player, Object owner) {
        var entry = images.registry.entries.get(owner);
        ImageFrame.Status status = ImageFrame.Status.UNAVAILABLE;
        if (entry != null && images.disabled(entry)) status = ImageFrame.Status.DISABLED;
        else if (images.available(player, owner) != null) status = ImageFrame.Status.AVAILABLE;
        return new ImageFrame(entry, status, (name, message) -> {
            if (warnings.add("image:" + name)) warn.accept(message);
        });
    }

    public static @Nullable PanelDelivery install(Plugin plugin) {
        try {
            var delivery = new PanelDelivery(plugin.getDataFolder().toPath(), plugin.getPluginMeta().getVersion(),
                    plugin.getLogger()::warning, new PaperDialogPresenter(), PanelPresenter::new, PanelWarmup::run);
            delivery.announceFirstUse = () -> plugin.getLogger().info(FrameworkMessages.plain(FrameworkKeys.UI_PANEL_FIRST_USE));
            delivery.controls.plugin = plugin;
            plugin.getServer().getPluginManager().registerEvents(delivery, plugin);
            delivery.reload(plugin.getConfig());
            return delivery;
        } catch (IOException | RuntimeException | LinkageError unavailable) {
            plugin.getLogger().warning(diagnostic("Dialog panels unavailable. Using plain dialogs.", unavailable));
            return null;
        }
    }

    PanelDelivery(Path directory, String version, Consumer<String> warn, DialogPresenter plain,
                  Function<PanelTheme, PanelPresenter> renderer) throws IOException {
        this(directory, version, warn, plain, renderer, PanelWarmup::compile);
    }

    PanelDelivery(Path directory, String version, Consumer<String> warn, DialogPresenter plain,
                  Function<PanelTheme, PanelPresenter> renderer, Runnable warmup) throws IOException {
        this.warmup = warmup;
        marker = directory.resolve("dialog-used");
        used = Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS);
        this.version = version;
        this.warn = warn;
        this.plain = plain;
        this.renderer = renderer;
        var base = PanelPack.generate();
        var overlay = ControlDelivery.pack();
        hash = HexFormat.of().parseHex(base.sha1());
        controls.hash = HexFormat.of().parseHex(overlay.sha1());
        controls.routes = routes = new PackRoutes(base,overlay,version.endsWith("-SNAPSHOT"),this::once);
    }

    @ApiStatus.Internal
    public boolean defer(UiSession<?> session, Consumer<Runnable> dispatch, Runnable render, Consumer<CloseCause> interrupt) {
        return prompts.defer(session, dispatch, render, interrupt);
    }

    @ApiStatus.Internal
    public void forget(UiSession<?> session) { prompts.forget(session); }

    @ApiStatus.Internal
    public void interrupt(Player player, CloseCause cause) { prompts.interrupt(player, cause); }

    public void reload(ConfigurationSection config) {
        prompts.reload();
        try {
            boolean local = routes.configure(config,controls.plugin);
            PanelSettings next = PanelSettings.read(config, version, message -> {
                if (message.equals(PanelSettings.NO_RELEASE)) once(message);
                else warn.accept(message);
            },local);
            controls.reload(config, version, warn, local);
            // Bukkit drops keys with no value, including unquoted hex colors parsed as comments.
            FrameworkConfigFile.written(marker.resolveSibling("config.yml").toFile(), "dialog-panel", "colors")
                    .keySet().forEach(name -> {
                        String key = "dialog-panel.colors." + name;
                        if (!config.isSet(key)) warn.accept("Missing value for " + key + ". Use a quoted '#RRGGBB'.");
                    });
            PanelPresenter nextPanel = renderer.apply(next.theme());
            boolean changed = settings == null || !settings.mode().equals(next.mode()) || !Objects.equals(settings.url(), next.url());
            images.reload(config, next, changed, warn);
            if (changed) {
                routes.reset();
                connections.replaceAll((player, state) -> State.STOPPED);
                failedDownloads.clear();
                downloadFailures = 0;
            }
            motion.enabled(next.animations() && !next.mode().equals("off"));
            settings = next;
            panel = nextPanel;
            if (started) checkLoadedSettings();
            warmIfNeeded();
        } catch (RuntimeException | LinkageError unavailable) {
            images.clear();
            panel = null;
            connections.replaceAll((player, state) -> State.STOPPED);
            warn.accept(diagnostic("Dialog panel settings could not be applied. Using plain dialogs.", unavailable));
        }
    }

    // Owners register during enable, after the initial configuration read.
    @EventHandler(priority = EventPriority.MONITOR)
    public void serverLoaded(ServerLoadEvent event) {
        checkStartupKeys();
    }

    private void checkStartupKeys() {
        if (started) return;
        started = true;
        checkLoadedSettings();
    }

    // The first config read runs before the framework message service is available.
    private void checkLoadedSettings() {
        images.checkKeys(warn);
        if (panel != null && settings.mode().equals("merged") && controls.plugin != null)
            controls.plugin.getLogger().info(FrameworkMessages.plain(FrameworkKeys.UI_PANEL_MERGED,
                    Arg.string("pack", PanelPack.FILE_NAME)));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void join(PlayerJoinEvent event) {
        checkStartupKeys();
        connections.putIfAbsent(event.getPlayer(), used && canOffer() ? State.CANDIDATE : State.STOPPED);
    }

    private boolean canOffer() {
        return panel != null && settings.url() != null && drawFailures < LIMIT && downloadFailures < LIMIT;
    }

    @EventHandler
    public void loaded(PlayerClientLoadedWorldEvent event) {
        Player player = event.getPlayer();
        if (mergedReady(player)) {
            if (controls.offer(player, this::once)) prompts.offered(player, ControlDelivery.ID, controls.plugin);
            return;
        }
        // Paper also fires this on timeout and will not fire it again for the late acknowledgment.
        if (!connections.replace(player, State.CANDIDATE, State.STOPPED) || !canOffer()) return;
        try {
            if (!player.isOnline() || failedDownloads.contains(player.getUniqueId()) || !PanelClient.supported(player)) return;
            // Paper 26.3 disconnects on ANY decline when the server pack is required, before firing the event.
            var server = player.getServer();
            var existing = server.getServerResourcePack();
            if (server.isResourcePackRequired() || (existing != null && PanelPack.ID.equals(existing.getId()))) {
                once("Server pack required or panel pack ID in use. Use dialog-panel.mode merged with your own pack.");
                return;
            }
            connections.put(player, State.WAITING);
            if (!routes.send(player,PanelPack.ID,hash,settings.url())) connections.put(player,State.STOPPED);
            else prompts.offered(player, PanelPack.ID, controls.plugin);
        } catch (RuntimeException | LinkageError failure) {
            connections.replace(player, State.STOPPED);
            once("Cannot offer the dialog panel pack. Using plain dialogs.", failure);
        }
    }

    private boolean mergedReady(Player player) {
        return settings != null && settings.mode().equals("merged") && player.isOnline() && ready(player);
    }

    @EventHandler
    public void status(PlayerResourcePackStatusEvent event) {
        prompts.answer(event.getPlayer(), event.getID());
        if (routes.consume(event)) return;
        if (!PanelPack.ID.equals(event.getID())) {
            auxiliaryStatus(event);
            return;
        }
        Player player = event.getPlayer();
        State state = connections.get(player);
        if (state == null || state == State.STOPPED) return;
        if (state == State.CANDIDATE) {
            connections.put(player, State.STOPPED); // Another sender already used this ID.
            return;
        }
        switch (event.getStatus()) {
            case ACCEPTED, DOWNLOADED -> { }
            case SUCCESSFULLY_LOADED -> {
                if (connections.replace(player, State.WAITING, State.LOADED)) {
                    if (downloadFailures < LIMIT) downloadFailures = 0;
                        offerExtras(player);
                }
            }
            case FAILED_DOWNLOAD -> {
                images.quit(player);
                connections.put(player, State.STOPPED);
                if (!failedDownloads.add(player.getUniqueId()) || downloadFailures >= LIMIT) return;
                downloadFailures++;
                if (downloadFailures == LIMIT) {
                    warn.accept("Dialog panel downloads failed for three players. Offers paused until restart or a source change. "
                            + "Change dialog-panel.mode or dialog-panel.url, reload and reconnect.");
                }
            }
            default -> {
                images.quit(player);
                connections.put(player, State.STOPPED);
            }
        }
    }

    private void offerExtras(Player player) {
        images.offer(player);
        if (!images.pending(player)) controls.offer(player, this::once);
        else if (controls.plugin != null) {
            // Missing status events must not block the optional pack indefinitely.
            Runnable offer = () -> {
                if (connections.get(player) == State.LOADED && player.isOnline())
                    controls.offer(player, this::once);
            };
            player.getScheduler().runDelayed(controls.plugin, ignored -> offer.run(),
                    () -> player.getServer().getGlobalRegionScheduler().execute(controls.plugin, offer), 1200L);
        }
    }

    private void auxiliaryStatus(PlayerResourcePackStatusEvent event) {
        controls.status(event, images.registry);
        if (images.status(event) && connections.get(event.getPlayer()) == State.LOADED)
            controls.offer(event.getPlayer(), this::once);
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        prompts.quit(event.getPlayer());
        routes.quit(event.getPlayer());
        controls.quit(event.getPlayer());
        motion.quit(event.getPlayer());
        images.quit(event.getPlayer());
        connections.remove(event.getPlayer());
    }

    /** @since 7.15.0 */
    public PanelMotion motion() { return motion; }

    @EventHandler
    public void changedWorld(PlayerChangedWorldEvent event) {
        controls.stop(event.getPlayer());
        motion.stop(event.getPlayer());
    }

    @EventHandler
    public void respawn(PlayerRespawnEvent event) {
        prompts.interrupt(event.getPlayer(), CloseCause.DEATH);
        controls.stop(event.getPlayer());
        motion.stop(event.getPlayer());
    }

    @Override
    public void show(Player viewer, DialogModel model, DialogTicket ticket) {
        show(viewer,model,ticket,null);
    }

    /** Resolve callback text only after this connection has accepted the panel pack. */
    public void show(Player viewer, DialogModel model, DialogTicket ticket, @Nullable Supplier<BuildScope> scope) {
        stopDecorations(viewer);
        boolean form = PanelPresenter.isForm(model);
        if (!tryPanel(viewer, model, ticket, form, scope)) plain.show(viewer, model, ticket);
        if (!form) markUsed();
    }

    public void markUsed() {
        if (!used) {
            used = true;
            warmIfNeeded();
            try {
                Files.createFile(marker);
            } catch (IOException | RuntimeException failure) {
                once("Cannot save dialog-used. After restart, offers resume after the next non-form dialog or component page (including FormPage).", failure);
                return;
            }
            if (canOffer()) announceFirstUse.run();
        }
    }

    private void warmIfNeeded() {
        // Merged packs are explicitly enabled. Automatic offers require a previous dialog.
        if (worker != null || panel == null) return;
        if (!settings.mode().equals("merged") && !(used && canOffer())) return;
        try {
            worker = Thread.ofPlatform().daemon().name("UltiTools panel warmup").unstarted(() -> {
                try {
                    warmup.run();
                } catch (RuntimeException | LinkageError failure) {
                    warn.accept(diagnostic("Panel warmup failed. Layouts will compile on demand.", failure));
                }
            });
            worker.start();
        } catch (RuntimeException | LinkageError failure) {
            once("Cannot start panel warmup. Layouts will compile on demand.", failure);
        }
    }

    public void stopDecorations(Player viewer) {
        motion.stop(viewer);
        controls.stop(viewer);
    }

    public Theme formTheme() {
        return settings.theme().formTheme();
    }

    /** @since 7.16.0 */
    @ApiStatus.Internal
    @ApiStatus.Experimental
    public Theme resolve(Theme declared) {
        return settings == null ? declared.resolve(null) : settings.theme().resolve(declared);
    }

    public Theme componentTheme() {
        return settings == null ? Theme.LIGHT : settings.theme().components();
    }

    public boolean ready(Player viewer) {
        return panel != null && drawFailures < LIMIT && (settings.mode().equals("merged")
                || connections.get(viewer) == State.LOADED) && PanelClient.supported(viewer);
    }

    /** Whether this client leaves out what a widget outside the scroll area draws inside it. */
    public boolean skipsHiddenWidgets(Player viewer) { return PanelClient.skipsHiddenWidgets(viewer); }

    private boolean tryPanel(Player viewer, DialogModel model, DialogTicket ticket, boolean form, @Nullable Supplier<BuildScope> scope) {
        if (!ready(viewer)) return false;
        try {
            // A later replacement can be silent. Versioned decorations disappear on a missing pack.
            var reason = scope == null ? panel.tryShow(viewer,model,ticket)
                    : panel.tryShow(viewer,model,ticket,scope.get());
            if (reason != null) {
                if (!form) warnLayout(reason, "Showing the original plain dialog.");
                return false;
            }
            drawFailures = 0;
            return true;
        } catch (RuntimeException | LinkageError failure) {
            if (failure instanceof DialogTextLimit limit) throw limit;
            once("Dialog panel rendering failed. Using plain dialogs.", failure);
            drawFailures++;
            if (drawFailures == LIMIT) warn.accept("Dialog panels disabled after three rendering failures until restart.");
            return false;
        }
    }

    static void nativePart(String part) {
        if (RENDER.isBound()) RENDER.get().delivery().warnLayout("unsupported " + part,
                "Using the default for this part. Use plain text within the slot or remove its custom style or renderer.");
    }

    static void nativeControls(String reason) {
        if (RENDER.isBound()) RENDER.get().delivery().warnLayout(reason, "Using native controls with a decorated title.");
    }

    private void warnLayout(String reason, String action) {
        if (layoutWarnings.size() >= 64) return;
        var owner = RENDER.isBound() ? RENDER.get().owner() : "unknown owner";
        String category = "Unsupported panel layout for " + owner + " (" + reason + "). ";
        if (layoutWarnings.add(category)) warn.accept(category + action);
    }

    private void once(String message) {
        once(message, null);
    }

    private void once(String message, @Nullable Throwable failure) {
        if (warnings.add(message)) warn.accept(failure == null ? message : diagnostic(message, failure));
    }

    private static String diagnostic(String message, Throwable failure) {
        // Messages, causes and suppressed exceptions may contain dialog text or the download URL.
        var result = new StringBuilder(message).append(' ').append(failure.getClass().getName());
        for (var frame : failure.getStackTrace()) result.append("\n\tat ").append(frame);
        return result.toString();
    }

    @Override
    public void dismiss(Player viewer) {
        stopDecorations(viewer);
        plain.dismiss(viewer);
    }

    @Override
    public void close() {
        prompts.clear();
        routes.close();
        if (worker != null && worker.isAlive()) {
            worker.interrupt();
            boolean interrupted = false;
            while (worker.isAlive()) {
                try {
                    worker.join();
                } catch (InterruptedException stopped) {
                    interrupted = true;
                }
            }
            if (interrupted) Thread.currentThread().interrupt();
        }
        motion.enabled(false);
        controls.clear();
        HandlerList.unregisterAll(this);
        images.clear();
        images.registry.clear();
        connections.clear();
        failedDownloads.clear();
        panel = null;
    }
}
