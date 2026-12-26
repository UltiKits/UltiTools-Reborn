package com.ultikits.ultitools.utils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

import com.ultikits.ultitools.entities.Capability;

/**
 * The operator's switches as UltiCloud protocol capabilities (plan 22-21, S-65, S-66).
 * <p>
 * <b>Mapping.</b> {@code MONITORING} → {@code telemetry}; {@code LOGS} → {@code logs}; {@code PLAYER_EVENTS} →
 * {@code events:players}, {@code events:commands}; {@code ultipanel.logging.error-reporting.enabled} →
 * {@code errors}; {@code COMMANDS} → {@code commands}; {@code PLAYER_ACTIONS} → {@code players:actions};
 * {@code FILE_READ} → {@code files:read}, {@code config:read}; {@code FILE_WRITE} → {@code files:write},
 * {@code config:write}; {@code FILE_DELETE} → {@code files:delete}; {@code SERVER_PROPERTIES} →
 * {@code properties:read}, {@code properties:write}. {@code power} is always declared, so the panel can show "turned
 * off by the operator" from {@code settings.powerActionsEnabled} while the handler refuses with
 * {@code power_disabled}; {@code link} is always declared, because a player link carries no action that is dangerous
 * to the server. {@code upm:pending} is always declared for listing and revoking pending module changes, with no
 * operator switch. {@code players:directory}, {@code players:bans} and {@code worlds:settings} are always declared too:
 * they say only that this version supports them, and their handlers answer {@code disabled_by_config} while the switch
 * is off (contract 2.4.0). {@code telemetry:performance} is always declared; its values are sent only with the
 * telemetry they are part of. {@code commands:complete} is always declared too: it says only that this version supports
 * it, and its handler answers {@code disabled_by_config} while {@code COMMANDS} is off (contract 2.4.0).
 * {@code files:manage} (contract 2.4.0) is always declared: it means that this version has the feature, and its handler
 * answers {@code disabled_by_config} while {@code FILE_WRITE} is off. {@code schedule} (contract 2.5.0)
 * is always declared as well, and {@link ScheduleRequestHandler} answers {@code disabled_by_config} while a switch is
 * off. {@code commands:formatted} is always declared; it adds a field to the result of a command that ran.
 * {@code server:info} and {@code telemetry:plugin-details} are always declared, because they say what this version can
 * do; {@code MONITORING} decides what is sent. {@code server:scan} (contract 2.4.0) is always declared: it says only
 * that this version supports it, and its handler answers {@code disabled_by_config} while {@code MONITORING} is off.
 * {@code files:transfer} (contract 2.5.0) is declared the same way; {@code FILE_READ} decides its downloads and
 * {@code FILE_WRITE} its uploads. {@code backups} is never declared. Module names {@code modules:<id>@<X.Y.Z>} follow,
 * sorted, and the whole list never exceeds {@link #MAX_NAMES}.
 * <p>
 * <b>Per request (S-66).</b> The hello list changes only on the next connection, so {@link #enabled(String)} reads the
 * switch again for every request; a switch turned off after the handshake refuses the request with
 * {@code capability_not_accepted} and {@link #refusal(String)} names its configuration key. Whether the gateway
 * accepted the capability at the handshake is checked separately, by the router's gate in {@link AgentProtocol}.
 * <p>
 * <b>Availability (22-22 fix).</b> A switched-on name whose feature cannot run on this server (the {@code telemetry}
 * of a server without a monitor) is neither declared nor admitted per request; its refusal says it is not available
 * instead of naming a switch that is already on. The hello and the router therefore read one predicate.
 */
final class AgentCapabilities {

    /** The configuration key of the error-report switch that decides {@code errors}. */
    static final String ERROR_REPORTING_KEY = "ultipanel.logging.error-reporting.enabled";
    /** The contract's bound on the names of one hello. */
    static final int MAX_NAMES = AgentProtocol.MAX_CAPABILITIES;

    private static final String ERRORS = "errors";
    private static final String POWER = "power";
    private static final String LINK = "link";
    static final String UPM_PENDING = "upm:pending";
    /** Upload only while someone is watching. No switch: what may be uploaded follows the kinds' own switches. */
    static final String ON_DEMAND = "on-demand";
    /** Declared whatever its switch says: the handler itself answers {@code disabled_by_config}. */
    static final String PLAYER_DIRECTORY = "players:directory";
    /** Always declared; {@link WorldSettingsHandler} checks its switches and names the one that is off. */
    static final String WORLD_SETTINGS = "worlds:settings";
    /** The {@code performance} fields. Declared whatever the switch: it says what this version can send. */
    static final String TELEMETRY_PERFORMANCE = "telemetry:performance";
    /** Declared whatever its switch says: the handler itself answers {@code disabled_by_config}. */
    static final String COMMAND_COMPLETION = "commands:complete";
    /** Always declared; the file handler checks {@link Capability#FILE_WRITE} and names it when it is off. */
    static final String FILES_MANAGE = "files:manage";
    /** Always declared; {@link ScheduleRequestHandler} checks its switches and names the one that is off. */
    static final String SCHEDULE = "schedule";
    /** The {@code formatted} field of {@code command.result}. No switch: it says what this version can send. */
    static final String COMMANDS_FORMATTED = "commands:formatted";
    /** The details of {@code plugins.snapshot}. Declared whatever the switch: it says what this version can send. */
    static final String TELEMETRY_PLUGIN_DETAILS = "telemetry:plugin-details";
    /** {@code server.info}. Declared whatever the switch; while it is off the request is answered so. */
    static final String SERVER_INFO = "server:info";
    /** Declared whatever its switch says: {@link ServerScanHandler} itself answers {@code disabled_by_config}. */
    static final String SERVER_SCAN = "server:scan";
    /** Always declared; the handler checks {@link Capability#FILE_READ} or {@link Capability#FILE_WRITE} and names it. */
    static final String FILES_TRANSFER = "files:transfer";
    private static final String MODULE_PREFIX = "modules:";
    private static final String UNAVAILABLE = "This capability is not available on this server.";

    /** The names every hello declares and no switch takes away here, in hello order. */
    private static final List<String> ALWAYS_DECLARED = List.of(
            POWER, LINK, UPM_PENDING, ON_DEMAND, PLAYER_DIRECTORY, BansHandler.CAPABILITY, WORLD_SETTINGS,
            TELEMETRY_PERFORMANCE, COMMAND_COMPLETION, FILES_MANAGE, SCHEDULE, COMMANDS_FORMATTED, SERVER_INFO,
            TELEMETRY_PLUGIN_DETAILS, SERVER_SCAN, FILES_TRANSFER);

    /** Contract name to the switch that decides it, in hello order; {@code null} is the error-report key. */
    private static final Map<String, Capability> SWITCHES = new LinkedHashMap<>();

    static {
        SWITCHES.put("telemetry", Capability.MONITORING);
        SWITCHES.put("logs", Capability.LOGS);
        SWITCHES.put("events:players", Capability.PLAYER_EVENTS);
        SWITCHES.put("events:commands", Capability.PLAYER_EVENTS);
        SWITCHES.put(ERRORS, null);
        SWITCHES.put("commands", Capability.COMMANDS);
        SWITCHES.put("players:actions", Capability.PLAYER_ACTIONS);
        SWITCHES.put("files:read", Capability.FILE_READ);
        SWITCHES.put("config:read", Capability.FILE_READ);
        SWITCHES.put("files:write", Capability.FILE_WRITE);
        SWITCHES.put("config:write", Capability.FILE_WRITE);
        SWITCHES.put("files:delete", Capability.FILE_DELETE);
        SWITCHES.put("properties:read", Capability.SERVER_PROPERTIES);
        SWITCHES.put("properties:write", Capability.SERVER_PROPERTIES);
    }

    private final Predicate<Capability> switchOn;
    private final BooleanSupplier errorReporting;
    private final Supplier<List<String>> moduleNames;
    private final Predicate<String> available;

    /**
     * @param switchOn       whether an operator switch is on now (production: {@link Capability#isEnabled()})
     * @param errorReporting whether {@value #ERROR_REPORTING_KEY} is on now
     * @param moduleNames    the {@code modules:<id>@<X.Y.Z>} names of the modules that answer requests
     */
    AgentCapabilities(Predicate<Capability> switchOn, BooleanSupplier errorReporting,
                      Supplier<List<String>> moduleNames) {
        this(switchOn, errorReporting, moduleNames, name -> true);
    }

    /**
     * @param switchOn       whether an operator switch is on now
     * @param errorReporting whether {@value #ERROR_REPORTING_KEY} is on now
     * @param moduleNames    the {@code modules:<id>@<X.Y.Z>} names of the modules that answer requests
     * @param available      whether the feature behind a switch-mapped contract name can run on this server now
     */
    AgentCapabilities(Predicate<Capability> switchOn, BooleanSupplier errorReporting,
                      Supplier<List<String>> moduleNames, Predicate<String> available) {
        this.switchOn = Objects.requireNonNull(switchOn, "switchOn");
        this.errorReporting = Objects.requireNonNull(errorReporting, "errorReporting");
        this.moduleNames = Objects.requireNonNull(moduleNames, "moduleNames");
        this.available = Objects.requireNonNull(available, "available");
    }

    /**
     * @return the names the next hello declares, framework names first in the order of the mapping, then module names
     *         sorted; at most {@link #MAX_NAMES}
     */
    List<String> helloCapabilities() {
        List<String> names = new ArrayList<>();
        for (String name : SWITCHES.keySet()) {
            if (enabled(name)) {
                names.add(name);
            }
        }
        names.addAll(ALWAYS_DECLARED);
        List<String> modules = moduleNames.get();
        if (modules != null) {
            for (String module : new TreeSet<>(modules)) {
                if (names.size() >= MAX_NAMES) {
                    break;
                }
                names.add(module);
            }
        }
        return Collections.unmodifiableList(names);
    }

    /**
     * @param contractCapability a contract capability name
     * @return the operator switch that decides it, or {@code null} when no {@link Capability} switch does (the
     *         error-report key, {@code power}, {@code link}, module names, an unknown name)
     */
    static Capability switchFor(String contractCapability) {
        return contractCapability == null ? null : SWITCHES.get(contractCapability);
    }

    /**
     * @param contractCapability a contract capability name, or the module sentinel
     * @return whether the operator allows it now: its switch for a mapped name; always for {@code power} and
     *         {@code players:directory}, {@code players:bans}, {@code worlds:settings}, {@code commands:complete},
     *         {@code files:manage}, {@code schedule}, {@code server:scan} and {@code files:transfer} (their handlers
     *         apply the switches), {@code link}, module names and the module sentinel; never for {@code backups} or an unknown name
     */
    boolean enabled(String contractCapability) {
        if (contractCapability == null) {
            return false;
        }
        if (ALWAYS_DECLARED.contains(contractCapability)
                || AgentProtocol.MODULE_CAPABILITY_SENTINEL.equals(contractCapability)
                || contractCapability.startsWith(MODULE_PREFIX)) {
            return true;
        }
        if (!SWITCHES.containsKey(contractCapability) || !available.test(contractCapability)) {
            return false;
        }
        Capability capability = SWITCHES.get(contractCapability);
        return capability == null ? errorReporting.getAsBoolean() : switchOn.test(capability);
    }

    /**
     * @param contractCapability a refused contract capability name
     * @return the refusal sentence naming the switch's configuration key, or a fixed sentence for a name no switch
     *         decides
     */
    String refusal(String contractCapability) {
        if (contractCapability == null || !SWITCHES.containsKey(contractCapability)
                || !available.test(contractCapability)) {
            return UNAVAILABLE;
        }
        Capability capability = SWITCHES.get(contractCapability);
        return capability == null ? Capability.configurableRefusal(ERROR_REPORTING_KEY) : capability.refusalMessage();
    }
}
