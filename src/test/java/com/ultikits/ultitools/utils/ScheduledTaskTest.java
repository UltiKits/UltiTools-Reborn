package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.contract.ContractFixtures;
import com.ultikits.ultitools.utils.ScheduledTask.LastRun;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The rules of one scheduled task: what is accepted, and when it runs. */
class ScheduledTaskTest {
    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    private static final String ID = "0b9f3c1e-8a55-4d2e-9d63-0c8d8f4d1c11";
    static final String DAILY = "{\"kind\":\"weekly\",\"days\":[1,2,3,4,5,6,7],\"time\":\"%s\"}";

    static JsonObject task(String when, String... actions) {
        return JsonParser.parseString("{\"id\":null,\"name\":\"Nightly restart\",\"enabled\":true,\"when\":" + when
                + ",\"onlyWhenEmpty\":false,\"actions\":[" + String.join(",", actions) + "]}").getAsJsonObject();
    }

    static String command(String text) {
        return "{\"kind\":\"command\",\"command\":\"" + text + "\"}";
    }

    static Stream<Arguments> contractCases() {
        return ContractFixtures.object("fixtures/schedule-task-check.json").getAsJsonArray("cases").asList().stream()
                .map(JsonElement::getAsJsonObject).map(one -> Arguments.of(one.get("name").getAsString(), one));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("contractCases")
    void everyContractCaseIsJudgedAsTheContractSays(String name, JsonObject one) {
        JsonObject task = one.getAsJsonObject("task");
        if (one.get("valid").getAsBoolean()) {
            assertThat(ScheduledTask.parse(task).toDefinition()).isEqualTo(task);
        } else {
            assertThatThrownBy(() -> ScheduledTask.parse(task)).isInstanceOfSatisfying(InvalidFrameException.class,
                    refused -> assertThat(refused.code()).isEqualTo("invalid_message"));
        }
    }

    @Test
    void theContractCasesAreNotEmpty() {
        assertThat(contractCases()).hasSizeGreaterThan(10);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", " ", " / ", "\u00a0", "/\u00a0 "})
    void aCommandThatIsEmptyOnceNormalisedIsRefused(String command) {
        assertThatThrownBy(() -> ScheduledTask.parse(task(DAILY.formatted("05:00"), command(command))))
                .isInstanceOf(InvalidFrameException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\\u0000", "\\n", "\\u007f", "\\u0085", "\\u009f", "\\u2028", "\\u2029"})
    void controlCharactersAndLineBreaksAreRefused(String escaped) {
        for (String action : List.of(command("say a" + escaped), "{\"kind\":\"announce\",\"text\":\"a" + escaped + "\"}")) {
            assertThatThrownBy(() -> ScheduledTask.parse(task(DAILY.formatted("05:00"), action)))
                    .isInstanceOf(InvalidFrameException.class);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"kind\":\"weekly\",\"days\":[],\"time\":\"05:00\"}", "{\"kind\":\"weekly\",\"days\":[0],\"time\":\"05:00\"}",
        "{\"kind\":\"weekly\",\"days\":[8],\"time\":\"05:00\"}", "{\"kind\":\"weekly\",\"days\":[1],\"time\":\"24:00\"}",
        "{\"kind\":\"weekly\",\"days\":[1],\"time\":\"5:00\"}", "{\"kind\":\"weekly\",\"days\":[1.5],\"time\":\"05:00\"}",
        "{\"kind\":\"interval\",\"minutes\":4}", "{\"kind\":\"interval\",\"minutes\":10081}",
        "{\"kind\":\"interval\",\"minutes\":5,\"time\":\"05:00\"}", "{\"kind\":\"cron\",\"minutes\":5}"})
    void aTimeOutsideTheContractIsRefused(String when) {
        assertThatThrownBy(() -> ScheduledTask.parse(task(when, command("say hi"))))
                .isInstanceOf(InvalidFrameException.class);
    }

    @Test
    void theNameLimitCountsUtf16Units() {
        JsonObject task = task(DAILY.formatted("05:00"), command("say hi"));
        task.addProperty("name", "\uD83D\uDE00".repeat(32));
        assertThat(ScheduledTask.parse(task).name()).hasSize(64);
        task.addProperty("name", "\uD83D\uDE00".repeat(33));
        assertThatThrownBy(() -> ScheduledTask.parse(task)).isInstanceOf(InvalidFrameException.class);
    }

    @Test
    void aRepeatedDayCountsOnce() {
        ScheduledTask task = ScheduledTask.parse(
                task("{\"kind\":\"weekly\",\"days\":[7,1,7],\"time\":\"05:00\"}", command("say hi")));
        assertThat(task.scheduled(Instant.parse("2026-06-01T06:00:00Z").toEpochMilli(), ZoneOffset.UTC)
                .nextRuns(ZoneOffset.UTC)).extracting(at -> Instant.ofEpochMilli(at).toString())
                .containsExactly("2026-06-07T05:00:00Z", "2026-06-08T05:00:00Z", "2026-06-14T05:00:00Z");
    }

    @Test
    void numbersAreStoredInTheirShortestForm() {
        // Gson reads a longer literal as text.
        String zeros = "0".repeat(1000);
        ScheduledTask weekly = ScheduledTask.parse(task("{\"kind\":\"weekly\",\"days\":[1." + zeros
                + ",7e0,1],\"time\":\"05:00\"}", "{\"kind\":\"restart\",\"warnMinutes\":3." + zeros + "}"));
        assertThat(weekly.toDefinition()).hasToString(task("{\"kind\":\"weekly\",\"days\":[1,7,1],\"time\":\"05:00\"}",
                "{\"kind\":\"restart\",\"warnMinutes\":3}").toString());
        ScheduledTask interval = ScheduledTask.parse(
                task("{\"kind\":\"interval\",\"minutes\":5." + zeros + "}", command("say hi")));
        assertThat(interval.toDefinition()).hasToString(
                task("{\"kind\":\"interval\",\"minutes\":5}", command("say hi")).toString());
    }

    /** New York 2026: 02:00 becomes 03:00 on 8 March; 02:00 becomes 01:00 on 1 November. */
    @ParameterizedTest(name = "after {0}, a daily {1} task runs at {2}")
    @CsvSource({
        "2026-03-07T12:00:00Z, 02:30, 2026-03-08T07:00:00Z",
        "2026-03-07T12:00:00Z, 02:00, 2026-03-08T07:00:00Z",
        "2026-03-07T12:00:00Z, 03:00, 2026-03-08T07:00:00Z",
        "2026-03-08T07:00:00Z, 02:30, 2026-03-09T06:30:00Z",
        "2026-10-31T12:00:00Z, 01:30, 2026-11-01T05:30:00Z",
        "2026-11-01T05:30:00Z, 01:30, 2026-11-02T06:30:00Z",
        "2026-11-01T06:10:00Z, 01:30, 2026-11-02T06:30:00Z",
        "2026-06-01T08:59:59.999Z, 05:00, 2026-06-01T09:00:00Z",
        "2026-06-01T09:00:00Z, 05:00, 2026-06-02T09:00:00Z"})
    void daylightSavingFollowsTheContract(String after, String time, String expected) {
        ScheduledTask daily = ScheduledTask.parse(task(DAILY.formatted(time), command("say hi")));
        assertThat(Instant.ofEpochMilli(daily.following(Instant.parse(after).toEpochMilli(), NEW_YORK)))
                .isEqualTo(Instant.parse(expected));
    }

    @Test
    void aSkippedMidnightRunsOnceAtTheFirstMomentOfTheNextHour() {
        // Beirut 2025-03-30: 00:00 becomes 01:00.
        ZoneId beirut = ZoneId.of("Asia/Beirut");
        ScheduledTask daily = ScheduledTask.parse(task(DAILY.formatted("00:30"), command("say hi")));
        long first = daily.following(LocalDateTime.of(2025, 3, 29, 12, 0).atZone(beirut).toInstant().toEpochMilli(), beirut);
        assertThat(Instant.ofEpochMilli(first).atZone(beirut).toLocalDateTime()).isEqualTo("2025-03-30T01:00");
        assertThat(Instant.ofEpochMilli(daily.following(first, beirut)).atZone(beirut).toLocalDateTime())
                .isEqualTo("2025-03-31T00:30");
    }

    @Test
    void onlyTheChosenDaysRunAndSundayIsSeven() {
        ScheduledTask weekly = ScheduledTask.parse(
                task("{\"kind\":\"weekly\",\"days\":[7,2],\"time\":\"05:00\"}", command("say hi")));
        // 2026-06-01 is a Monday.
        ScheduledTask scheduled = weekly.scheduled(Instant.parse("2026-06-01T06:00:00Z").toEpochMilli(), ZoneOffset.UTC);
        assertThat(scheduled.nextRuns(ZoneOffset.UTC)).extracting(at -> Instant.ofEpochMilli(at).toString())
                .containsExactly("2026-06-02T05:00:00Z", "2026-06-07T05:00:00Z", "2026-06-09T05:00:00Z");
        assertThat(weekly.disabled().scheduled(0, ZoneOffset.UTC).nextRuns(ZoneOffset.UTC)).isEmpty();
    }

    @Test
    void anIntervalCountsFromItsAnchorAndNeverRunsAtTheAnchorItself() {
        ScheduledTask interval = ScheduledTask.parse(task("{\"kind\":\"interval\",\"minutes\":10}", command("say hi")))
                .saved(ID, 1_000_000L, null, 0);
        assertThat(interval.scheduled(1_000_000L, ZoneOffset.UTC).nextRuns(ZoneOffset.UTC))
                .containsExactly(1_600_000L, 2_200_000L, 2_800_000L);
        assertThat(interval.scheduled(2_200_000L, ZoneOffset.UTC).next()).isEqualTo(2_800_000L);
        // The clock was set back a little after the task was enabled.
        assertThat(interval.scheduled(990_000L, ZoneOffset.UTC).next()).isEqualTo(1_600_000L);
    }

    @Test
    void runsAfterTheYear9999AreNotListed() {
        ScheduledTask interval = ScheduledTask.parse(task("{\"kind\":\"interval\",\"minutes\":5}", command("say hi")))
                .saved(ID, ScheduledTask.MAX_TIME - 300_000L, null, 0);
        assertThat(interval.scheduled(ScheduledTask.MAX_TIME - 300_000L, ZoneOffset.UTC).nextRuns(ZoneOffset.UTC))
                .containsExactly(ScheduledTask.MAX_TIME);
    }

    @Test
    void aTaskIsNotScheduledAgainForAMomentItWasStartedFor() {
        long five = Instant.parse("2026-06-01T05:00:00Z").toEpochMilli();
        ScheduledTask daily = ScheduledTask.parse(task(DAILY.formatted("05:00"), command("say hi"))).saved(ID, 0, null, five);
        assertThat(daily.scheduled(five - 60_000L, ZoneOffset.UTC).next()).isEqualTo(five + 86_400_000L);
        // More than a day back means the clock was wrong before.
        assertThat(daily.scheduled(five - 90_000_000L, ZoneOffset.UTC).next()).isEqualTo(five - 86_400_000L);
    }

    @Test
    void aMessageIsCutToTheContractWithoutHalfACharacter() {
        assertThat(new LastRun(0, "failed", "error", "a".repeat(499) + "\uD83D\uDE00").message()).isEqualTo("a".repeat(499));
        assertThat(new LastRun(0, "failed", "error", "a\uD83D b").message()).isEqualTo("a? b");
        assertThat(new LastRun(0, "failed", "error", "").message()).isNull();
        assertThat(new LastRun(0, "failed", "error", "x".repeat(600)).message()).hasSize(500);
    }

    @Test
    void theStoredFormKeepsEverythingAndRefusesAnythingElse() {
        ScheduledTask task = ScheduledTask.parse(task("{\"kind\":\"weekly\",\"days\":[1],\"time\":\"05:00\"}",
                "{\"kind\":\"announce\",\"text\":\"hi\"}", "{\"kind\":\"restart\",\"warnMinutes\":3}"))
                .saved(ID, 42L, new LastRun(7, "skipped", "players_online", null), 7);
        assertThat(ScheduledTask.parseStored(task.toStored())).isEqualTo(task);

        for (String[] change : new String[][] {{"extra", "1"}, {"id", "null"}, {"anchor", "-1"},
            {"lastRun", "{\"at\":1,\"outcome\":\"failed\",\"reason\":null,\"message\":null}"},
            {"lastRun", "{\"at\":1,\"outcome\":\"succeeded\",\"reason\":\"error\",\"message\":null}"},
            {"lastRun", "{\"at\":1,\"outcome\":\"failed\",\"reason\":\"other\",\"message\":null}"}}) {
            JsonObject stored = task.toStored();
            stored.add(change[0], JsonParser.parseString(change[1]));
            assertThatThrownBy(() -> ScheduledTask.parseStored(stored)).as(String.join("=", change))
                    .isInstanceOf(InvalidFrameException.class);
        }
        JsonObject wrongAction = task.toStored();
        JsonArray actions = new JsonArray();
        actions.add(JsonNull.INSTANCE);
        wrongAction.add("actions", actions);
        assertThatThrownBy(() -> ScheduledTask.parseStored(wrongAction)).isInstanceOf(InvalidFrameException.class);
    }
}
