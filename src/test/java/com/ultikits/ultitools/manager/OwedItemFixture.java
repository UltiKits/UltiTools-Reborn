package com.ultikits.ultitools.manager;

import static org.mockito.Mockito.lenient;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

/** The real manager and a real SQLite table for tests outside this package. Needs a mocked UltiTools instance. */
public final class OwedItemFixture implements AutoCloseable {
    public final OwedItemManager manager;
    private final Scheduler scheduler;
    private final DataStore store;
    private final DataOperator<OwedItemRow> rows;
    private boolean closed;

    public OwedItemFixture(Path folder, Scheduler scheduler) {
        this.scheduler = scheduler;
        FrameworkScheduling.install(scheduler);
        UltiTools framework = UltiTools.getInstance();
        lenient().when(framework.getDataFolder()).thenReturn(folder.toFile());
        lenient().when(framework.getConfig()).thenReturn(new YamlConfiguration());
        store = new SQLiteDataStore();
        lenient().when(framework.getDataStore()).thenReturn(store);
        rows = store.getOperator(new DataScope("UltiTools", folder.toFile(), Set.of(OwedItemRow.class)), OwedItemRow.class);
        manager = new OwedItemManager();
    }

    /** Stores a record as a server that crashed during the delivery leaves it. */
    public String crashedDelivery(UUID player, String reason, List<ItemStack> items, long started) {
        OwedItemRow row = OwedItemRow.of("module:Shop", player, reason, items);
        row.setState(OwedItemRow.DELIVERING);
        row.setServer("survival (host:25565)");
        row.setStarted(started);
        row.setClaim(UUID.randomUUID().toString());
        rows.insertIfAbsent(row);
        return row.getId();
    }

    /** Another server delivers the same record again and stops halfway, which makes it a new attempt. */
    public void attemptAgain(String id) {
        OwedItemRow row = rows.getById(id);
        row.setClaim(UUID.randomUUID().toString());
        rows.updateIf(row);
    }

    public String state(String id) { return rows.getById(id).getState(); }

    /** Keeps the storage thread busy, so that what is asked of it next waits until the returned action runs. */
    public Runnable holdStorage() throws ReflectiveOperationException {
        var field = OwedItemManager.class.getDeclaredField("storage");
        field.setAccessible(true); // NOPMD - the order of a stop and a decision cannot be fixed from outside
        var held = new CountDownLatch(1);
        ((ExecutorService) field.get(manager)).execute(() -> {
            try { held.await(30, TimeUnit.SECONDS); } catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
        });
        return held::countDown;
    }

    /** Lets the storage thread finish, as a stopping server does. */
    public void stop() {
        if (!closed) {
            closed = true;
            manager.close();
        }
    }

    @Override public void close() {
        stop();
        FrameworkScheduling.uninstall(scheduler);
        DataStoreManager.unregister(store);
    }
}
