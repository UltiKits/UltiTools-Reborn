package com.ultikits.ultitools.stub;

import static net.bytebuddy.matcher.ElementMatchers.named;
import static net.bytebuddy.matcher.ElementMatchers.none;
import static net.bytebuddy.matcher.ElementMatchers.takesArguments;

import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.lang.instrument.Instrumentation;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.implementation.MethodDelegation;
import net.bytebuddy.implementation.bind.annotation.Argument;
import net.bytebuddy.implementation.bind.annotation.FieldValue;
import net.bytebuddy.implementation.bind.annotation.This;
import net.bytebuddy.matcher.ElementMatcher;
import net.bytebuddy.pool.TypePool;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.platform.launcher.LauncherSession;
import org.junit.platform.launcher.LauncherSessionListener;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.scheduler.BukkitSchedulerMock;
import org.mockbukkit.mockbukkit.scheduler.paper.PaperScheduledTask;
import org.mockbukkit.mockbukkit.world.WorldMock;

/**
 * Gives the last MockBukkit for Minecraft 1.21.8 the methods that the one for 26.3 has, with the same behavior.
 * Without them a test aborts, or fails because the framework catches the exception.
 */
public final class OlderMockBukkit implements LauncherSessionListener {

    private static final String MOCKS = "org.mockbukkit.mockbukkit.";
    private static final Map<String, List<String>> MISSING = Map.of(
            "ServerMock", List.of("getGlobalRegionScheduler", "isGlobalTickThread", "isOwnedByCurrentRegion"),
            "entity.EntityMock", List.of("getScheduler"),
            "entity.ItemMock", List.of("setOwner", "getOwner"),
            "inventory.InventoryMock", List.of("getHolder"),
            "inventory.ItemStackMock", List.of("editPersistentDataContainer"),
            "world.WorldMock", List.of("getKey"),
            "scheduler.BukkitSchedulerMock", List.of("getPendingTasks"),
            "MockBukkitInternalAPIBridge", List.of("restricted"));
    private static boolean installed;

    /** Whether the tests run on the MockBukkit for Minecraft 1.21.8. */
    public static boolean inUse() {
        return OlderMockBukkit.class.getClassLoader().getResource(
                MOCKS.replace('.', '/') + "scheduler/paper/FoliaGlobalRegionScheduler.class") == null;
    }

    /** Before any test: Mockito returns a class to the bytes it was loaded with, so a later change would not last. */
    @Override
    public void launcherSessionOpened(LauncherSession session) {
        Instrumentation agent = inUse() && !installed ? agent() : null;
        if (agent != null) {
            installed = true;
            install(agent);
        }
    }

    private static void install(Instrumentation agent) {
        AgentBuilder builder = new AgentBuilder.Default().disableClassFormatChanges().ignore(none())
                .with(AgentBuilder.Listener.StreamWriting.toSystemError().withErrorsOnly());
        for (var missing : MISSING.entrySet()) {
            builder = builder.type(named(MOCKS + missing.getKey()))
                    .transform((type, description, loader, module, domain) -> add(type, missing.getValue()));
        }
        builder.installOn(agent);
    }

    /** Mockito runs as an agent, so a second one is not necessary. Maven lists the tests in a JVM without it. */
    private static Instrumentation agent() {
        try {
            return (Instrumentation) Class.forName("org.mockito.internal.PremainAttach").getMethod("getInstrumentation")
                    .invoke(null);
        } catch (ReflectiveOperationException changed) {
            throw new LinkageError("Mockito has no agent", changed);
        }
    }

    private static DynamicType.Builder<?> add(DynamicType.Builder<?> type, List<String> names) {
        // Not Answers.class: it would load the mock that is being loaded.
        var answers = TypePool.Default.ofSystemLoader().describe(OlderMockBukkit.class.getName() + "$Answers").resolve();
        DynamicType.Builder<?> changed = type;
        for (String name : names) {
            ElementMatcher.Junction<MethodDescription> method = named(name);
            if ("getHolder".equals(name)) {
                method = method.and(takesArguments(boolean.class));
            }
            changed = changed.method(method).intercept(
                    MethodDelegation.withDefaultConfiguration().filter(named(name)).to(answers));
        }
        return changed;
    }

    /** One method for each of the same name above. */
    public static final class Answers {

        private static final Map<Item, UUID> OWNERS = new WeakHashMap<>();

        private Answers() { }

        public static GlobalRegionScheduler getGlobalRegionScheduler(
                @FieldValue("scheduler") BukkitSchedulerMock scheduler) {
            return new GlobalScheduler(scheduler);
        }

        public static boolean isGlobalTickThread(@This ServerMock server) {
            return server.isPrimaryThread();
        }

        public static boolean isOwnedByCurrentRegion(@This ServerMock server) {
            return server.isPrimaryThread();
        }

        public static EntityScheduler getScheduler(@This Entity entity) {
            return new SchedulerOfEntity(Bukkit.getScheduler(), entity);
        }

        public static void setOwner(@This Item item, @Argument(0) UUID owner) {
            OWNERS.put(item, owner);
        }

        public static UUID getOwner(@This Item item) {
            return OWNERS.get(item);
        }

        public static InventoryHolder getHolder(@This Inventory inventory) {
            return inventory.getHolder();
        }

        public static boolean editPersistentDataContainer(@This ItemStack item,
                @Argument(0) Consumer<PersistentDataContainer> edit) {
            return item.editMeta(meta -> edit.accept(meta.getPersistentDataContainer()));
        }

        public static List<BukkitTask> getPendingTasks(@FieldValue("scheduledTasks") Object tasks)
                throws ReflectiveOperationException {
            var all = tasks.getClass().getDeclaredMethod("getCurrentTaskList");
            all.setAccessible(true); // NOPMD - MockBukkit offers no other way
            var pending = new ArrayList<BukkitTask>();
            for (Object task : (List<?>) all.invoke(tasks)) {
                if (!((org.mockbukkit.mockbukkit.scheduler.ScheduledTask) task).isCancelled()) {
                    pending.add((BukkitTask) task);
                }
            }
            return pending;
        }

        public static NamespacedKey getKey(@This WorldMock world) {
            return NamespacedKey.minecraft(world.getName().toLowerCase(java.util.Locale.ROOT));
        }

        public static Predicate<CommandSourceStack> restricted(@Argument(0) Predicate<CommandSourceStack> requirement) {
            return requirement;
        }
    }

    private record GlobalScheduler(BukkitScheduler scheduler) implements GlobalRegionScheduler {

        @Override
        public void execute(Plugin plugin, Runnable run) {
            scheduler.runTask(plugin, run);
        }

        @Override
        public ScheduledTask run(Plugin plugin, Consumer<ScheduledTask> task) {
            var made = new PaperScheduledTask(plugin, task);
            scheduler.runTask(plugin, made::run);
            return made;
        }

        @Override
        public ScheduledTask runDelayed(Plugin plugin, Consumer<ScheduledTask> task, long delay) {
            var made = new PaperScheduledTask(plugin, task);
            scheduler.runTaskLater(plugin, made::run, delay);
            return made;
        }

        @Override
        public ScheduledTask runAtFixedRate(Plugin plugin, Consumer<ScheduledTask> task, long first, long period) {
            var made = new PaperScheduledTask(plugin, task);
            scheduler.runTaskTimer(plugin, made::run, first, period);
            return made;
        }

        @Override
        public void cancelTasks(Plugin plugin) {
            scheduler.cancelTasks(plugin);
        }
    }

    private record SchedulerOfEntity(BukkitScheduler scheduler, Entity entity) implements EntityScheduler {

        @Override
        public boolean execute(Plugin plugin, Runnable run, Runnable retired, long delay) {
            scheduler.runTaskLater(plugin, () -> whileValid(run, retired), delay);
            return entity.isValid();
        }

        @Override
        public ScheduledTask run(Plugin plugin, Consumer<ScheduledTask> task, Runnable retired) {
            var made = new PaperScheduledTask(plugin, task);
            scheduler.runTask(plugin, () -> whileValid(made::run, retired));
            return made;
        }

        @Override
        public ScheduledTask runDelayed(Plugin plugin, Consumer<ScheduledTask> task, Runnable retired, long delay) {
            var made = new PaperScheduledTask(plugin, task);
            scheduler.runTaskLater(plugin, () -> whileValid(made::run, retired), delay);
            return made;
        }

        @Override
        public ScheduledTask runAtFixedRate(Plugin plugin, Consumer<ScheduledTask> task, Runnable retired, long first,
                long period) {
            var made = new PaperScheduledTask(plugin, task);
            scheduler.runTaskTimer(plugin, () -> whileValid(made::run, retired), first, period);
            return made;
        }

        private void whileValid(Runnable run, Runnable retired) {
            if (entity.isValid()) {
                run.run();
            } else if (retired != null) {
                retired.run();
            }
        }
    }
}
