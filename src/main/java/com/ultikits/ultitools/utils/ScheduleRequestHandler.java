package com.ultikits.ultitools.utils;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.manager.RemoteActionLog;
import com.ultikits.ultitools.utils.ScheduledTasks.Refusal;
import com.ultikits.ultitools.websocket.CloudChannel;
import com.ultikits.ultitools.websocket.CloudRequest;
import com.ultikits.ultitools.websocket.CloudRequestHandler;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jetbrains.annotations.ApiStatus;

/**
 * Answers {@code schedule.list}, {@code schedule.save}, {@code schedule.delete} and {@code schedule.run} (contract
 * 2.5.0) from {@link ScheduledTasks}; internal, not for module use.
 *
 * <p><b>Switches.</b> The capability is declared whatever the switches say, so this handler checks them before anything
 * else: the list needs {@link Capability#MONITORING}, the other three need {@link Capability#SCHEDULE}. While that one is
 * off, the task service is not called at all.</p>
 *
 * <p><b>Changes.</b> A change is answered once it is on disk, from the task thread. Every change names the revision it
 * was made from, and the task thread refuses any other than the current one. That covers two open pages as well as a
 * request that is repeated because its answer was lost.</p>
 *
 * <p><b>What is shown.</b> The list carries the commands as they were saved, with every argument, because the panel sends
 * them back with the next save. The action log gets the name and id of the task and the error code, never the text of a
 * command or announcement.</p>
 */
@ApiStatus.Internal
final class ScheduleRequestHandler implements CloudRequestHandler {
    static final String LIST = "schedule.list";
    static final String SAVE = "schedule.save";
    static final String DELETE = "schedule.delete";
    static final String RUN = "schedule.run";
    static final List<String> TYPES = List.of(LIST, SAVE, DELETE, RUN);

    private static final long MAX_REVISION = (1L << 53) - 1;
    private static final String REVISION = "revision";
    private static final String DISABLED = "disabled_by_config";
    private static final String PANEL_ACTOR = "panel";
    private static final Logger LOGGER = Logger.getLogger(ScheduleRequestHandler.class.getName());

    private final ScheduledTasks tasks;
    private final Predicate<Capability> switches;
    private final BooleanSupplier restartSupported;
    private final Consumer<RemoteActionLog.Entry> actionLog;

    /** One request that changes something: where its answer goes, and what the action log calls it. */
    private record Call(CloudRequest request, CloudChannel channel, String action, String target) { }

    /** A change that is on disk: the data of the answer, and the task as the action log names it. */
    private record Done(JsonObject data, String target) { }

    /**
     * @param tasks            the scheduled tasks of this server
     * @param switches         whether an operator switch is on now
     * @param restartSupported whether the restart script exists; asked for every list
     * @param actionLog        receives one entry per change, except for a run that started: it records itself
     */
    ScheduleRequestHandler(ScheduledTasks tasks, Predicate<Capability> switches, BooleanSupplier restartSupported,
                           Consumer<RemoteActionLog.Entry> actionLog) {
        this.tasks = tasks;
        this.switches = switches;
        this.restartSupported = restartSupported;
        this.actionLog = actionLog;
    }

    @Override
    public void handle(CloudRequest request, CloudChannel channel) {
        boolean list = LIST.equals(request.type());
        Capability needed = list ? Capability.MONITORING : Capability.SCHEDULE;
        if (!switches.test(needed)) {
            if (!list) {
                actionLog.accept(RemoteActionLog.Entry.denied(needed, request.type(), request.type(), PANEL_ACTOR,
                        needed.refusalMessage()));
            }
            error(request, channel, new Refusal(DISABLED, needed.getConfigPath(), needed.refusalMessage()));
            return;
        }
        PayloadReader payload = new PayloadReader(request.id(), request.payload());
        switch (request.type()) {
            case LIST -> list(request, channel, payload);
            case SAVE -> save(request, channel, payload);
            case DELETE -> delete(request, channel, payload);
            default -> run(request, channel, payload);
        }
    }

    private void list(CloudRequest request, CloudChannel channel, PayloadReader payload) {
        payload.keys(new String[0]);
        ScheduledTasks.State state;
        try {
            state = tasks.snapshot();
        } catch (Refusal unreadable) {
            error(request, channel, unreadable);
            return;
        }
        ZonedDateTime now = tasks.now();
        String zone = now.getZone().getId();
        JsonObject data = new JsonObject();
        data.addProperty(REVISION, state.revision());
        // Without a real zone name, such as "GMT+08:00", the panel uses the offset.
        data.addProperty("timezone", ZoneId.getAvailableZoneIds().contains(zone) ? zone : null);
        data.addProperty("utcOffsetMinutes", now.getOffset().getTotalSeconds() / 60);
        JsonArray list = new JsonArray();
        for (ScheduledTask task : state.tasks()) {
            JsonObject one = task.toDefinition();
            JsonArray next = new JsonArray();
            tasks.nextRuns(task).forEach(next::add);
            one.add("nextRuns", next);
            one.add("lastRun", task.lastRunJson());
            list.add(one);
        }
        data.add("tasks", list);
        data.addProperty("writable", switches.test(Capability.SCHEDULE));
        data.addProperty("setting", Capability.SCHEDULE.getConfigPath());
        data.addProperty("commandsEnabled", switches.test(Capability.COMMANDS));
        data.addProperty("powerEnabled", switches.test(Capability.POWER_ACTIONS));
        data.addProperty("restartSupported", restartSupported.getAsBoolean());
        channel.replyOk(request.id(), LIST + ".result", data);
    }

    private void save(CloudRequest request, CloudChannel channel, PayloadReader payload) {
        long revision;
        ScheduledTask task;
        try {
            payload.keys(new String[] {REVISION, "task"});
            revision = payload.integer(REVISION, 0, MAX_REVISION);
            task = ScheduledTask.parse(payload.object("task"));
        } catch (InvalidFrameException invalid) {
            // Unlike the others, a save has this code on its own result, so the page can show it.
            error(request, channel, new Refusal(invalid.code(), null, invalid.getMessage()));
            return;
        }
        boolean created = task.id() == null;
        Call call = new Call(request, channel, SAVE + (created ? ".create" : ".update"),
                label(task.name(), created ? "new" : task.id()));
        change(call, tasks.save(revision, task.toDefinition()).thenApply(saved -> {
            JsonObject data = revision(saved.revision());
            data.addProperty("id", saved.id());
            return new Done(data, label(task.name(), saved.id()));
        }));
    }

    private void delete(CloudRequest request, CloudChannel channel, PayloadReader payload) {
        payload.keys(new String[] {REVISION, "id"});
        long revision = payload.integer(REVISION, 0, MAX_REVISION);
        String id = payload.string("id", 36, 36, ContractPrimitives.MC_UUID);
        Call call = new Call(request, channel, DELETE, stored(id));
        change(call, tasks.delete(revision, id).thenApply(next -> new Done(revision(next), call.target())));
    }

    private void run(CloudRequest request, CloudChannel channel, PayloadReader payload) {
        payload.keys(new String[] {"id"});
        String id = payload.string("id", 36, 36, ContractPrimitives.MC_UUID);
        Call call = new Call(request, channel, RUN, stored(id));
        tasks.run(id).whenComplete((reason, failure) -> {
            if (failure != null) {
                refused(call, failure);
                return;
            }
            if (reason != null) {
                deny(call, reason);
            }
            JsonObject data = new JsonObject();
            data.addProperty("started", reason == null);
            data.addProperty("reason", reason);
            channel.replyOk(request.id(), RUN + ".result", data);
        });
    }

    private void change(Call call, CompletableFuture<Done> change) {
        change.whenComplete((done, failure) -> {
            if (failure != null) {
                refused(call, failure);
                return;
            }
            actionLog.accept(RemoteActionLog.Entry.allowed(Capability.SCHEDULE, call.action(), done.target(), PANEL_ACTOR));
            call.channel().replyOk(call.request().id(), call.request().type() + ".result", done.data());
        });
    }

    private void refused(Call call, Throwable failure) {
        Throwable cause = failure.getCause() == null ? failure : failure.getCause();
        Refusal refusal;
        if (cause instanceof Refusal known) {
            refusal = known;
        } else {
            LOGGER.log(Level.WARNING, "UltiCloud: " + call.request().type() + " failed.", cause);
            refusal = new Refusal("internal_error", null, "The request could not be processed.");
        }
        deny(call, DISABLED.equals(refusal.code()) ? refusal.getMessage() : refusal.code());
        error(call.request(), call.channel(), refusal);
    }

    private void deny(Call call, String reason) {
        actionLog.accept(RemoteActionLog.Entry.denied(Capability.SCHEDULE, call.action(), call.target(), PANEL_ACTOR, reason));
    }

    private static void error(CloudRequest request, CloudChannel channel, Refusal refusal) {
        JsonObject details = null;
        if (refusal.detail() != null) {
            details = new JsonObject();
            details.addProperty(DISABLED.equals(refusal.code()) ? "setting" : "matched", refusal.detail());
        }
        channel.replyError(request.id(), request.type() + ".result", refusal.code(), refusal.getMessage(), details);
    }

    private static JsonObject revision(long revision) {
        JsonObject data = new JsonObject();
        data.addProperty(REVISION, revision);
        return data;
    }

    private static String label(String name, String id) {
        return name + " (" + id + ")";
    }

    /** The task with this id as the action log names it, or only the id when there is none. */
    private String stored(String id) {
        try {
            return tasks.snapshot().tasks().stream().filter(task -> task.id().equals(id)).findFirst()
                    .map(task -> label(task.name(), id)).orElse(id);
        } catch (Refusal unreadable) {
            // The answer to the request says so.
            return id;
        }
    }
}
