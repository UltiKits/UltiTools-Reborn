package com.ultikits.ultitools.utils;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.manager.CommandExecutionManager;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.zone.ZoneOffsetTransition;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.jetbrains.annotations.ApiStatus;

/**
 * One scheduled task of this server, checked against the contract's {@code schedule-task} rules. Immutable.
 *
 * @param definition the checked fields of {@code schedule.save}; never changed, never handed out
 * @param when    the parsed {@code when}
 * @param actions the parsed {@code actions}
 * @param anchor  when the task was enabled or its time last changed; an interval counts from here
 * @param lastRun the last result, or {@code null} before the first run
 * @param next    the next run in epoch milliseconds, {@link #NEVER} while disabled; not stored
 * @param fired   the last moment this task was started for, 0 for none; not stored
 */
@ApiStatus.Internal
public record ScheduledTask(JsonObject definition, When when, List<Action> actions, long anchor, LastRun lastRun,
                            long next, long fired) {
    static final long NEVER = Long.MAX_VALUE;
    /** The contract's largest timestamp, the end of the year 9999. */
    static final long MAX_TIME = 253402300799999L;
    /** A clock set back by more than this was wrong before; waiting for it to catch up could take years. */
    static final long MAX_CLOCK_STEP_BACK_MS = TimeUnit.DAYS.toMillis(1);
    static final String COMMAND = "command";
    static final String ANNOUNCE = "announce";
    static final String RESTART = "restart";
    private static final int MAX_TEXT = 4096;
    private static final int MAX_MESSAGE = 500;
    /** Every {@code reason} the contract knows. */
    static final String[] REASONS = {"players_online", "commands_disabled", "power_disabled", "power_unsupported",
        "command_blocked", "still_running", "error", "cancelled"};
    private static final String[] DEFINITION = {"id", "name", "enabled", "when", "onlyWhenEmpty", "actions"};
    private static final Pattern UUID = Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private static final Pattern TIME = Pattern.compile("([01][0-9]|2[0-3]):[0-5][0-9]");
    private static final Pattern ONE_LINE =
            Pattern.compile("[^\\x{0}-\\x{1F}\\x{7F}-\\x{9F}\\x{2028}\\x{2029}]+");

    /** Weekly on {@code days} (1 is Monday) at {@code time}, or every {@code minutes} when {@code time} is null. */
    public record When(List<Integer> days, LocalTime time, int minutes) { }

    /** A command or announcement with its {@code text}, or a restart after {@code warnMinutes}. */
    public record Action(String kind, String text, int warnMinutes) { }

    /** The contract's {@code lastRun}; {@code reason} is null only after success. */
    public record LastRun(long at, String outcome, String reason, String message) {
        static final String SUCCEEDED = "succeeded";
        static final String SKIPPED = "skipped";
        static final String FAILED = "failed";

        /** Cuts the message to the contract's length, never inside a character, so that it can always be stored. */
        public LastRun {
            if (message != null) {
                int end = Math.min(message.length(), MAX_MESSAGE);
                if (end < message.length() && Character.isHighSurrogate(message.charAt(end - 1))) {
                    end--;
                }
                String valid = new String(message.substring(0, end).getBytes(StandardCharsets.UTF_8),
                        StandardCharsets.UTF_8);
                message = valid.isEmpty() ? null : valid;
            }
        }
    }

    /** @throws InvalidFrameException if {@code json} is not a task the contract's {@code schedule.save} allows */
    static ScheduledTask parse(JsonObject json) {
        return parse(json, new PayloadReader(null, json).keys(DEFINITION), 0L, null);
    }

    /** @throws InvalidFrameException if {@code json} is not what {@link #toStored()} writes */
    static ScheduledTask parseStored(JsonObject json) {
        PayloadReader in = new PayloadReader(null, json).keys(DEFINITION, "anchor", "lastRun");
        in.string("id", 36, 36, UUID);
        LastRun lastRun = null;
        if (!in.required("lastRun").isJsonNull()) {
            PayloadReader run = new PayloadReader(null, in.object("lastRun"))
                    .keys(new String[] {"at", "outcome", "reason", "message"});
            String outcome = run.enumValue("outcome", LastRun.SUCCEEDED, LastRun.SKIPPED, LastRun.FAILED);
            boolean succeeded = LastRun.SUCCEEDED.equals(outcome);
            if (succeeded != run.required("reason").isJsonNull()) {
                throw invalid("lastRun has a reason exactly when it did not succeed");
            }
            lastRun = new LastRun(run.integer("at", 0, MAX_TIME), outcome,
                    succeeded ? null : run.enumValue("reason", REASONS),
                    run.required("message").isJsonNull() ? null : run.string("message", 1, MAX_MESSAGE, null));
        }
        JsonObject definition = json.deepCopy();
        definition.remove("anchor");
        definition.remove("lastRun");
        return parse(definition, in, in.integer("anchor", 0, MAX_TIME), lastRun);
    }

    private static ScheduledTask parse(JsonObject definition, PayloadReader in, long anchor, LastRun lastRun) {
        if (!in.required("id").isJsonNull()) {
            in.string("id", 36, 36, UUID);
        }
        line(in, "name", 64);
        in.bool("enabled");
        in.bool("onlyWhenEmpty");
        List<Action> actions = new ArrayList<>();
        int chars = 0;
        for (JsonElement element : in.array("actions", 1, 10)) {
            Action action = parseAction(object(element));
            if (!actions.isEmpty() && RESTART.equals(actions.getLast().kind())) {
                throw invalid("restart must be the last action");
            }
            chars += action.text() == null ? 0 : action.text().length();
            actions.add(action);
        }
        if (chars > MAX_TEXT) {
            throw invalid("the commands and announcements are longer than " + MAX_TEXT + " characters");
        }
        When when = parseWhen(in.object("when"));
        return new ScheduledTask(withShortNumbers(definition.deepCopy(), when, actions.getLast()), when,
                List.copyOf(actions), anchor, lastRun, NEVER, lastRun == null ? 0L : lastRun.at());
    }

    /** Puts the parsed numbers back: 5 may have arrived as 5.000 with a thousand zeros. */
    private static JsonObject withShortNumbers(JsonObject definition, When when, Action last) {
        JsonObject time = definition.getAsJsonObject("when");
        if (when.time() == null) {
            time.addProperty("minutes", when.minutes());
        } else {
            JsonArray days = new JsonArray();
            when.days().forEach(days::add);
            time.add("days", days);
        }
        if (RESTART.equals(last.kind())) {
            definition.getAsJsonArray("actions").asList().getLast().getAsJsonObject()
                    .addProperty("warnMinutes", last.warnMinutes());
        }
        return definition;
    }

    private static When parseWhen(JsonObject json) {
        PayloadReader in = new PayloadReader(null, json);
        if ("interval".equals(in.enumValue("kind", "weekly", "interval"))) {
            in.keys(new String[] {"kind", "minutes"});
            return new When(List.of(), null, (int) in.integer("minutes", 5, 10080));
        }
        in.keys(new String[] {"kind", "days", "time"});
        List<Integer> days = new ArrayList<>();
        for (JsonElement day : in.array("days", 1, 7)) {
            JsonObject one = new JsonObject();
            one.add("day", day);
            days.add((int) new PayloadReader(null, one).integer("day", 1, 7));
        }
        return new When(List.copyOf(days), LocalTime.parse(in.string("time", 5, 5, TIME)), 0);
    }

    private static Action parseAction(JsonObject json) {
        PayloadReader in = new PayloadReader(null, json);
        String kind = in.enumValue("kind", COMMAND, ANNOUNCE, RESTART);
        if (RESTART.equals(kind)) {
            in.keys(new String[] {"kind", "warnMinutes"});
            return new Action(kind, null, (int) in.integer("warnMinutes", 0, 30));
        }
        String key = COMMAND.equals(kind) ? "command" : "text";
        in.keys(new String[] {"kind", key});
        String text = line(in, key, 1000);
        if (COMMAND.equals(kind) && CommandExecutionManager.canonicalCommandLine(text).isEmpty()) {
            throw invalid("a command is empty");
        }
        return new Action(kind, text, 0);
    }

    /** One line of text; the limit counts UTF-16 units, as the contract does. */
    private static String line(PayloadReader in, String key, int max) {
        String text = in.string(key, 1, max, ONE_LINE);
        if (text.length() > max || !StandardCharsets.UTF_8.newEncoder().canEncode(text)) {
            throw invalid(key + " is too long or holds half a character");
        }
        return text;
    }

    static JsonObject object(JsonElement element) {
        if (!element.isJsonObject()) {
            throw invalid("expected an object");
        }
        return element.getAsJsonObject();
    }

    private static InvalidFrameException invalid(String message) {
        return new InvalidFrameException("invalid_message", null, "Invalid scheduled task: " + message + ".");
    }

    /** @return a copy of the fields of {@code schedule.save}, which {@code schedule.list} and the file repeat */
    JsonObject toDefinition() {
        return definition.deepCopy();
    }

    /** @return the contract's {@code lastRun}, JSON null before the first run */
    JsonElement lastRunJson() {
        if (lastRun == null) {
            return JsonNull.INSTANCE;
        }
        JsonObject json = new JsonObject();
        json.addProperty("at", lastRun.at());
        json.addProperty("outcome", lastRun.outcome());
        json.addProperty("reason", lastRun.reason());
        json.addProperty("message", lastRun.message());
        return json;
    }

    JsonObject toStored() {
        JsonObject json = toDefinition();
        json.addProperty("anchor", anchor);
        json.add("lastRun", lastRunJson());
        return json;
    }

    /** Whether the task ends with a restart. */
    boolean restarts() {
        return RESTART.equals(actions.getLast().kind());
    }

    boolean runsCommands() {
        return actions.stream().anyMatch(action -> COMMAND.equals(action.kind()));
    }

    /** @return the UUID, or null for a task that is not saved yet */
    public String id() {
        return definition.get("id").isJsonNull() ? null : definition.get("id").getAsString();
    }

    public String name() {
        return definition.get("name").getAsString();
    }

    public boolean enabled() {
        return definition.get("enabled").getAsBoolean();
    }

    boolean onlyWhenEmpty() {
        return definition.get("onlyWhenEmpty").getAsBoolean();
    }

    /** The same definition under {@code newId}, with other run data. */
    ScheduledTask saved(String newId, long newAnchor, LastRun result, long lastFired) {
        JsonObject changed = toDefinition();
        changed.addProperty("id", newId);
        return new ScheduledTask(changed, when, actions, newAnchor, result, next, lastFired);
    }

    ScheduledTask withLastRun(LastRun result) {
        return new ScheduledTask(definition, when, actions, anchor, result, next, fired);
    }

    ScheduledTask startedFor(long at) {
        return new ScheduledTask(definition, when, actions, anchor, lastRun, next, at);
    }

    ScheduledTask disabled() {
        JsonObject changed = toDefinition();
        changed.addProperty("enabled", false);
        return new ScheduledTask(changed, when, actions, anchor, lastRun, NEVER, fired);
    }

    /** Works out the next run after {@code now}, never one this task was already started for (the clock went back). */
    ScheduledTask scheduled(long now, ZoneId zone) {
        long done = when.time() == null ? Math.max(fired, anchor) : fired;
        long after = done > now && done - now <= MAX_CLOCK_STEP_BACK_MS ? done : now;
        return new ScheduledTask(definition, when, actions, anchor, lastRun,
                enabled() ? following(after, zone) : NEVER, fired);
    }

    /**
     * The first run strictly after {@code after}. A local time that daylight saving skips runs at the first moment
     * after the gap; one that occurs twice runs the first time only.
     */
    long following(long after, ZoneId zone) {
        if (when.time() == null) {
            long period = TimeUnit.MINUTES.toMillis(when.minutes());
            return anchor + (Math.floorDiv(after - anchor, period) + 1) * period;
        }
        // One day back: a gap at midnight moves a run into the following day.
        LocalDate day = Instant.ofEpochMilli(after).atZone(zone).toLocalDate().minusDays(1);
        while (true) {
            if (when.days().contains(day.getDayOfWeek().getValue())) {
                LocalDateTime local = day.atTime(when.time());
                ZoneOffsetTransition change = zone.getRules().getTransition(local);
                // ZonedDateTime.of would shift a skipped 02:30 to 03:30, not to 03:00.
                long at = (change != null && change.isGap() ? change.getInstant()
                        : ZonedDateTime.of(local, zone).toInstant()).toEpochMilli();
                if (at > after) {
                    return at;
                }
            }
            day = day.plusDays(1);
        }
    }

    /** @return the next three runs, earliest first, without any the contract cannot carry; empty while disabled */
    List<Long> nextRuns(ZoneId zone) {
        List<Long> runs = new ArrayList<>(3);
        for (long at = next; enabled() && runs.size() < 3 && at <= MAX_TIME; at = following(at, zone)) {
            runs.add(at);
        }
        return runs;
    }
}
