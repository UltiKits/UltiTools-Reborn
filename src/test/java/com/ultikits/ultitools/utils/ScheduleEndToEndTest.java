package com.ultikits.ultitools.utils;

import static com.ultikits.ultitools.utils.ScheduledTaskTest.DAILY;
import static com.ultikits.ultitools.utils.ScheduledTaskTest.command;
import static com.ultikits.ultitools.utils.ScheduledTaskTest.task;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.contract.ContractSchemas;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.manager.RemoteActionLog;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.bukkit.Server;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockito.stubbing.Answer;

/** The schedule requests from the stub gateway, through the production wiring, to the task file and back. */
@DisplayName("schedule end to end: gateway to task file and back")
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class ScheduleEndToEndTest {
    private static final String SWITCH = "ultipanel.capabilities.schedule";
    private static final String ANNOUNCE = "{\"kind\":\"announce\",\"text\":\"Good night\"}";

    @TempDir
    Path temp;
    private V2StubSession session;
    private Path file;
    private ScheduledTasks tasks;
    private final Queue<Runnable> serverThread = new ConcurrentLinkedQueue<>();
    /** Which method of the task service the request handler called, and on which thread. */
    private final Set<String> calls = ConcurrentHashMap.newKeySet();

    @BeforeEach
    void setUp() throws Exception {
        MockBukkitHelper.ensureCleanState();
        ServerMock server = MockBukkit.mock(spy(new ServerMock()));
        YamlConfiguration spigotYml = new YamlConfiguration();
        spigotYml.set("settings.restart-script", Files.writeString(temp.resolve("start.sh"), "").toString());
        Server.Spigot spigot = mock(Server.Spigot.class);
        when(spigot.getConfig()).thenReturn(spigotYml);
        doReturn(spigot).when(server).spigot();
        session = new V2StubSession(temp, server).realCommands();
        file = temp.resolve("tasks/schedule.json");
    }

    @AfterEach
    void tearDown() throws Exception {
        if (tasks != null) {
            tasks.close();
        }
        session.close();
        MockBukkitHelper.safeUnmock();
    }

    private void start() throws Exception {
        session.start(plugin -> {
            tasks = new ScheduledTasks(file, Clock.systemUTC(), System::nanoTime, serverThread::add,
                    plugin.getCommandExecutionManager(), BukkitPowerExecutor.create(),
                    entry -> plugin.getRemoteActionLog().record(entry));
            Answer<Object> real = delegatesTo(tasks);
            ScheduledTasks observed = mock(ScheduledTasks.class, call -> {
                calls.add(call.getMethod().getName() + " on " + Thread.currentThread().getName());
                return real.answer(call);
            });
            when(plugin.getScheduledTasks()).thenReturn(observed);
        });
        session.reply("status", 1);
    }

    private static JsonObject saving(long revision, JsonObject task) {
        JsonObject payload = new JsonObject();
        payload.addProperty("revision", revision);
        payload.add("task", task);
        return payload;
    }

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    /** Sends one request and returns the payload of its answer, the {@code count}-th of its type. */
    private JsonObject answer(String type, JsonObject payload, int count) throws Exception {
        String id = session.send(type, null, payload).get("id").getAsString();
        return reply(type, id, count);
    }

    private JsonObject reply(String type, String id, int count) throws Exception {
        session.await(() -> {
            for (Runnable next = serverThread.poll(); next != null; next = serverThread.poll()) {
                next.run();
            }
            return session.stub().gateway().received(type + ".result").size() >= count;
        }, type + ".result");
        JsonObject frame = session.stub().gateway().received(type + ".result").get(count - 1);
        ContractSchemas.assertFrameValid(frame);
        assertThat(frame.get("replyTo").getAsString()).isEqualTo(id);
        return frame.getAsJsonObject("payload");
    }

    private static void assertDisabled(JsonObject payload, String setting) {
        assertThat(payload.get("code").getAsString()).as(payload.toString()).isEqualTo("disabled_by_config");
        assertThat(payload.getAsJsonObject("details").get("setting").getAsString()).isEqualTo(setting);
    }

    private String declared(int hello) throws Exception {
        return session.reply("hello", hello).getAsJsonObject("payload").getAsJsonArray("capabilities").toString();
    }

    @Test
    @DisplayName("the capability is declared while its switch is off; only the list is answered")
    void switchedOffIsDeclaredAndOnlyReadable() throws Exception {
        start();
        assertThat(declared(1)).contains("\"schedule\"");
        JsonObject data = answer("schedule.list", null, 1).getAsJsonObject("data");
        assertThat(data.get("writable").getAsBoolean()).isFalse();
        assertThat(data.get("restartSupported").getAsBoolean()).as("read from spigot.yml").isTrue();
        assertDisabled(answer("schedule.save", null, 1), SWITCH);
        assertDisabled(answer("schedule.delete", null, 1), SWITCH);
        assertDisabled(answer("schedule.run", null, 1), SWITCH);
        assertThat(file.getParent()).doesNotExist();
        assertThat(session.actions()).extracting(RemoteActionLog.Entry::getVerdict)
                .containsOnly(RemoteActionLog.Verdict.DENIED).hasSize(3);

        session.config().set(Capability.MONITORING.getConfigPath(), false);
        assertDisabled(answer("schedule.list", null, 2), Capability.MONITORING.getConfigPath());
    }

    @Test
    @DisplayName("create, list, run, change and delete")
    void aTaskFromCreationToDeletion() throws Exception {
        session.config().set(SWITCH, true);
        session.config().set(Capability.COMMANDS.getConfigPath(), true);
        start();
        JsonObject task = task(DAILY.formatted("05:00"), ANNOUNCE);
        JsonObject saved = answer("schedule.save", saving(0, task), 1).getAsJsonObject("data");
        assertThat(saved.get("revision").getAsLong()).isEqualTo(1);
        String id = saved.get("id").getAsString();
        assertThat(Files.readString(file)).contains(id, "Good night");

        JsonObject run = answer("schedule.run", json("{\"id\":\"" + id + "\"}"), 1);
        assertThat(run.toString()).isEqualTo("{\"status\":\"ok\",\"data\":{\"started\":true,\"reason\":null}}");
        tasks.submit(() -> null).join();
        JsonObject listed = answer("schedule.list", null, 1).getAsJsonObject("data").getAsJsonArray("tasks").get(0)
                .getAsJsonObject();
        assertThat(listed.getAsJsonObject("lastRun").get("outcome").getAsString()).isEqualTo("succeeded");
        assertThat(listed.getAsJsonArray("nextRuns")).hasSize(3);

        JsonObject changed = task(DAILY.formatted("06:30"), command("say hi"));
        changed.addProperty("id", id);
        assertThat(answer("schedule.save", saving(1, changed), 2).toString())
                .isEqualTo("{\"status\":\"ok\",\"data\":{\"revision\":2,\"id\":\"" + id + "\"}}");
        assertThat(answer("schedule.delete", json("{\"revision\":2,\"id\":\"" + id + "\"}"), 1).toString())
                .isEqualTo("{\"status\":\"ok\",\"data\":{\"revision\":3}}");
        assertThat(answer("schedule.list", null, 2).getAsJsonObject("data").getAsJsonArray("tasks")).isEmpty();
        assertThat(session.actions()).extracting(RemoteActionLog.Entry::getAction).containsExactly(
                "schedule.save.create", "schedule.run", "schedule.save.update", "schedule.delete");
        assertThat(session.stub().accessLog().count("WS-INVALID")).isZero();
        // Reading and saving can take long, so none of it may hold up the thread that receives the messages.
        String worker = " on " + SerialRequestWorker.THREAD_NAME;
        assertThat(calls).contains("nextRuns" + worker, "save" + worker, "run" + worker, "delete" + worker)
                .allSatisfy(call -> assertThat(call).endsWith(worker));
    }

    @Test
    @DisplayName("the connection drops before the answer; the same create after the reconnect does not add a task")
    void repeatedCreateAfterAReconnect() throws Exception {
        session.config().set(SWITCH, true);
        start();
        JsonObject create = saving(0, task(DAILY.formatted("05:00"), ANNOUNCE));
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch queued = new CountDownLatch(1);
        tasks.submit(() -> {
            queued.countDown();
            try {
                release.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return null;
        });
        queued.await();
        session.send("schedule.save", null, create);
        // The list is answered after the save was handed to the task thread, because both wait in one queue.
        assertThat(answer("schedule.list", null, 1).getAsJsonObject("data").get("revision").getAsLong()).isZero();
        session.stub().gateway().closeLive(1000, null);
        session.await(() -> session.stub().gateway().openConnections() == 0, "the closed connection");
        release.countDown();
        session.await(() -> session.stub().gateway().received("status").size() >= 2, "the next connection");
        assertThat(session.stub().gateway().received("schedule.save.result")).as("the answer was lost").isEmpty();

        assertThat(answer("schedule.save", create, 1).get("code").getAsString()).isEqualTo("schedule_changed");
        assertThat(answer("schedule.list", null, 2).getAsJsonObject("data").getAsJsonArray("tasks")).hasSize(1);
    }

    @Test
    @DisplayName("a gateway that did not accept the capability cannot use it")
    void anUnacceptedCapabilityIsRefused() throws Exception {
        session.config().set(SWITCH, true);
        start();
        session.stub().gateway().refuseCapabilities(Set.of("schedule"));
        session.stub().gateway().closeLive(1000, null);
        session.await(() -> session.stub().gateway().received("status").size() >= 2, "the next connection");
        assertThat(declared(2)).contains("\"schedule\"");
        int count = 0;
        for (String type : ScheduleRequestHandler.TYPES) {
            String id = session.send(type, null, null).get("id").getAsString();
            JsonObject refusal = session.reply("error", ++count);
            assertThat(refusal.get("replyTo").getAsString()).isEqualTo(id);
            assertThat(refusal.getAsJsonObject("payload").get("code").getAsString()).isEqualTo("capability_not_accepted");
        }
        assertThat(file.getParent()).doesNotExist();
    }
}
