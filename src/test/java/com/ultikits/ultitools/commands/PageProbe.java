package com.ultikits.ultitools.commands;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.scheduling.internal.PaperBackend;
import com.ultikits.ultitools.scheduling.internal.PaperSchedulerEngine;
import com.ultikits.ultitools.ui.FrameworkRuntimeFixture;
import com.ultikits.ultitools.ui.dialog.ButtonRole;
import com.ultikits.ultitools.ui.dialog.ClockedDialogs;
import com.ultikits.ultitools.ui.dialog.DialogModel;
import com.ultikits.ultitools.ui.dialog.DialogPresenter;
import com.ultikits.ultitools.ui.dialog.DialogTicket;
import io.papermc.paper.dialog.DialogResponseView;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** Runs pages in the real session runtime and answers the dialogs a player without the resource pack gets. */
final class PageProbe implements DialogPresenter, AutoCloseable {
    final FrameworkRuntimeFixture runtime = new FrameworkRuntimeFixture();
    final PluginManager manager = mock(PluginManager.class);
    final List<DialogModel> shown = new ArrayList<>();
    private final CommandMessageTestSupport text = new CommandMessageTestSupport("en");
    private final PlayerMock player;
    private DialogTicket ticket;
    private boolean open;
    private long now;

    /** Needs the mocked UltiTools instance and the mocked command services. */
    PageProbe(PlayerMock player) {
        this.player = player;
        var ui = runtime.service("UltiTools");
        // Every look at the clock is a second later, so no click is refused for coming too early.
        runtime.register(ClockedDialogs.create(text.messages(), this, Logger.getAnonymousLogger(), ui.owner(),
                () -> now += 1_000_000_000L));
        Scheduler commands = CommandRuntime.scheduler();
        TaskContext viewer = runtime.scheduler().entity(player);
        TaskContext async = runtime.scheduler().async();
        TaskContext global = runtime.scheduler().global();
        lenient().when(commands.entity(same(player))).thenReturn(viewer);
        lenient().when(commands.async()).thenReturn(async);
        lenient().when(commands.global()).thenReturn(global);
        lenient().when(manager.frameworkUi()).thenReturn(ui);
        lenient().when(manager.getPluginList()).thenReturn(List.of());
        lenient().when(UltiTools.getInstance().getPluginManager()).thenReturn(manager);
    }

    @Override public void show(Player viewer, DialogModel model, DialogTicket answers) {
        shown.add(model);
        ticket = answers;
        open = true;
    }

    @Override public void dismiss(Player viewer) { open = false; }

    boolean open() { return open; }

    void ticks(int ticks) { runtime.advanceTicks(ticks); }

    /** Waits until the page on screen takes clicks that change something. */
    void read() { ticks(20); }

    /** The second half of a double click that began on the page before. Gives what it must not start every chance to happen. */
    void clickAgain(String label) throws InterruptedException {
        ticks(5);
        click(label);
        Thread.sleep(100);
        ticks(5);
    }

    /** Ticks until the condition holds while workers run in real time. */
    void until(BooleanSupplier done) throws InterruptedException {
        for (int i = 0; i < 1000 && !done.getAsBoolean(); i++) {
            ticks(1);
            Thread.sleep(5);
        }
        if (!done.getAsBoolean()) {
            throw new AssertionError("Still waiting. On screen: " + (open ? screen() : "nothing")
                    + runtime.warnings().stream().map(record -> "\n" + record.getThrown()).toList());
        }
    }

    void untilShows(String words) throws InterruptedException { until(() -> open && screen().contains(words)); }

    /** Everything the dialog says, one line for each text and button. */
    String screen() {
        var model = shown.getLast();
        var lines = new StringBuilder(plain(model.title())).append('\n');
        if (model.summary() != null) { lines.append(plain(model.summary())).append('\n'); }
        model.body().forEach(line -> lines.append(plain(line)).append('\n'));
        buttons().forEach(label -> lines.append('[').append(label).append("]\n"));
        return lines.toString();
    }

    List<String> buttons() { return shown.getLast().buttons().stream().map(button -> plain(button.label())).toList(); }

    DialogModel.Button button(String label) {
        return shown.getLast().buttons().stream().filter(button -> plain(button.label()).equals(label)).findFirst()
                .orElseThrow(() -> new AssertionError("No " + label + " in " + screen()));
    }

    void click(String label) { answer(button(label).role(), null); }

    void answer(ButtonRole role, DialogResponseView response) {
        ticket.accept(role, response, player);
        ticks(1);
    }

    void escape() { answer(new ButtonRole.Cancel(), null); }

    /** @return the background work of commands from now on, which waits until the test runs it */
    List<Runnable> holdWork() {
        var held = new ArrayList<Runnable>();
        TaskContext async = mock(TaskContext.class);
        doAnswer(call -> held.add(call.getArgument(0))).when(async).execute(any());
        when(async.run(any())).thenAnswer(call -> {
            held.add(call.getArgument(0));
            return CommandTestExtension.acceptedTask();
        });
        when(CommandRuntime.scheduler().async()).thenReturn(async);
        return held;
    }

    /** Disables UltiTools as a stopping server does, after which Paper refuses every task of the plugin. */
    List<LogRecord> disable() {
        var log = new CopyOnWriteArrayList<LogRecord>();
        var logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord entry) { log.add(entry); }
            @Override public void flush() { /* Kept in memory. */ }
            @Override public void close() { /* No resources. */ }
        });
        PaperBackend refusing = mock(PaperBackend.class, call -> {
            throw new IllegalPluginAccessException("Plugin attempted to register task while disabled");
        });
        var viewer = new PaperSchedulerEngine(logger, refusing, Thread::start).newOwner("UltiTools").entity(player);
        when(CommandRuntime.scheduler().entity(player)).thenReturn(viewer);
        when(UltiTools.getInstance().isEnabled()).thenReturn(false);
        return log;
    }

    static String plain(Component value) { return CommandMessageTestSupport.plain(value); }

    /** @return the next chat line, or null */
    String chat() {
        var message = player.nextComponentMessage();
        return message == null ? null : plain(message);
    }

    @Override public void close() {
        runtime.close();
        text.close();
    }
}
