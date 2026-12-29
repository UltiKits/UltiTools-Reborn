package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.context.PluginCodeSource;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.item.ItemRenderer;
import com.ultikits.ultitools.ui.dialog.panel.ImageRegistry;
import com.ultikits.ultitools.ui.dialog.panel.PanelDelivery;
import com.ultikits.ultitools.ui.layout.DialogImages;
import com.ultikits.ultitools.listeners.UiDialogInterruptListener;
import com.ultikits.ultitools.listeners.UiQuitListener;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.ui.UiService;
import com.ultikits.ultitools.ui.chest.ChestBackend;
import com.ultikits.ultitools.ui.chest.ChestListener;
import com.ultikits.ultitools.ui.container.FrameworkContainerRuntime;
import com.ultikits.ultitools.ui.dialog.DialogBackend;
import com.ultikits.ultitools.ui.dialog.DialogPresenter;
import com.ultikits.ultitools.ui.runtime.InventoryHold;
import com.ultikits.ultitools.ui.runtime.UiRuntime;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;

/**
 * Framework-owned assembly and per-host UI lifetime.
 * All methods must be called on the server thread.
 */
@ApiStatus.Internal
public final class UiManager implements AutoCloseable {
    private final UiRuntime runtime;
    private ImageRegistry images = new ImageRegistry();
    private final ChestListener chestListener;
    private final UiQuitListener quitListener;
    private final UiDialogInterruptListener interruptListener;
    private final Map<Object, UiService> services = new IdentityHashMap<>();

    /** Retains the runtime and the listeners that belong to it. */
    public UiManager(UiRuntime runtime, DialogBackend dialogs) {
        this.runtime = Objects.requireNonNull(runtime, "runtime");
        chestListener = new ChestListener(runtime);
        quitListener = new UiQuitListener(runtime);
        interruptListener = new UiDialogInterruptListener(dialogs);
    }

    /** Assembles both backends on the framework scheduler, never on a module's scheduler. */
    public static UiManager create(Scheduler frameworkScheduler, Messages frameworkMessages, ItemRenderer items,
                                   Logger logger, Thread serverThread, DialogPresenter presenter) {
        FrameworkContainerRuntime containers = new FrameworkContainerRuntime(
                () -> serverThread.equals(Thread.currentThread()), frameworkMessages::send);
        UiRuntime runtime = new UiRuntime(frameworkScheduler, containers, logger, serverThread);
        DialogBackend dialogs = new DialogBackend(frameworkMessages, presenter, logger, runtime::ownerName);
        runtime.register(dialogs);
        runtime.register(new ChestBackend(runtime, items, frameworkMessages, frameworkScheduler));
        var manager = new UiManager(runtime, dialogs);
        if (presenter instanceof PanelDelivery panels) manager.images = panels.imageRegistry();
        return manager;
    }

    /** Issues exactly one service per module instance; names do not identify a module copy. */
    public UiService serviceFor(UltiToolsPlugin plugin) {
        return serviceFor(plugin, plugin.getPluginName());
    }

    UiService serviceFor(Object ownerToken, String name) {
        return serviceFor(ownerToken, name, player -> InventoryHold.NONE);
    }

    UiService serviceFor(Object ownerToken, String name, Function<Player, InventoryHold> holds) {
        return services.computeIfAbsent(ownerToken, token -> runtime.service(name, holds));
    }

    void bindImages(Object owner, String name, PluginCodeSource source, SimpleContainer context, Plugin framework) {
        context.registerType(DialogImages.class, images.bind(services.get(owner), PlayerHoldManager.ownerId(owner, name),
                source, () -> framework.getDataFolder().toPath(), (level, message) -> framework.getLogger().log(level, message)));
    }

    /** Ends a copy's sessions before its tasks, storage or unload hook can be retired. */
    public void unload(UltiToolsPlugin plugin) {
        unload((Object) plugin);
    }

    void unload(Object ownerToken) {
        UiService service = services.remove(ownerToken);
        if (service != null) {
            images.remove(service);
            runtime.unload(service);
        }
    }

    /** Installs event routing before any module can display a screen. */
    public void registerListeners(Plugin bukkitPlugin) {
        Bukkit.getPluginManager().registerEvents(chestListener, bukkitPlugin);
        Bukkit.getPluginManager().registerEvents(quitListener, bukkitPlugin);
        Bukkit.getPluginManager().registerEvents(interruptListener, bukkitPlugin);
    }

    UiRuntime runtime() { return runtime; }

    /** Starts the common storage-wait budget before the framework unloads its first module. */
    public void beginShutdown() { runtime.beginShutdown(); }

    /** Explicitly closed before root-container destruction retires the framework scheduler. */
    @Override
    public void close() {
        try { runtime.close(); } finally {
            HandlerList.unregisterAll(chestListener);
            HandlerList.unregisterAll(quitListener);
            HandlerList.unregisterAll(interruptListener);
            images.clear();
            services.clear();
        }
    }
}
