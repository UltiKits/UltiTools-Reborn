package com.ultikits.ultitools.entities;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import com.ultikits.ultitools.UltiTools;

/**
 * The panel-facing remote surface, sliced into thirteen independently-switchable capabilities plus
 * the {@link #NONE} sentinel for protocol-level messages.
 * <p>
 * Each config-backed constant owns its own {@code ultipanel.capabilities.*} key, its own D-08
 * shipped default, and the comment lines the capability migration attaches when it writes the key
 * for the first time. {@link #isEnabled()} is the single config read every inbound and outbound
 * capability gate consults; as of 6.3.1 the UltiCloud protocol v2 router reads it for every
 * request.
 *
 * @since 6.3.0
 */
public enum Capability {

    MONITORING("monitoring", true, Arrays.asList(
            "Whether the panel may receive live server monitoring data (TPS, memory, world/player snapshots).",
            "Turning it off stops the framework from sending the status and metrics messages that are the panel's only liveness updates; whether the panel then shows the server as offline depends on the panel's own status cache, not on this framework.",
            "面板是否可以接收服务器实时监控数据（TPS、内存、世界/玩家快照）。",
            "关闭后框架将停止发送状态与指标消息（这是面板获得存活更新的唯一来源）；面板是否因此显示离线，取决于面板自身的状态缓存，而非本框架。"
    )),
    LOGS("logs", true, Arrays.asList(
            "Whether the panel receives the live console log stream.",
            "面板是否可以接收实时控制台日志流。"
    )),
    PLAYER_EVENTS("player-events", true, Arrays.asList(
            "Whether the panel may receive live player join, quit and command events (there is no chat event).",
            "面板是否可以接收玩家上线、下线与命令等实时事件（没有聊天事件）。"
    )),
    FILE_READ("file-read", true, Arrays.asList(
            "Whether the panel may read, list and download files within the editable roots.",
            "面板是否可以在可编辑根目录内读取、列出与下载文件。"
    )),
    FILE_WRITE("file-write", false, Arrays.asList(
            "Whether the panel may write or upload files within the editable roots.",
            "面板是否可以在可编辑根目录内写入或上传文件。"
    )),
    FILE_DELETE("file-delete", false, Arrays.asList(
            "Whether the panel may delete files within the editable roots. Directories are never deleted remotely.",
            "面板是否可以在可编辑根目录内删除文件。目录永远不会被远程删除。"
    )),
    COMMANDS("commands", false, Arrays.asList(
            "Whether the panel may execute server commands remotely.",
            "面板是否可以远程执行服务器命令。"
    )),
    SERVER_PROPERTIES("server-properties", false, Arrays.asList(
            "Whether the panel may read and edit server.properties safe keys.",
            "面板是否可以读取与编辑 server.properties 的安全白名单键。"
    )),
    POWER_ACTIONS("power-actions", false, Arrays.asList(
            "Whether the panel may stop or restart this server through the structured power action, which does not pass through the command blocklist.",
            "面板是否可以通过结构化电源动作停止或重启本服务器；该动作不经过命令黑名单。"
    )),
    PLAYER_ACTIONS("player-actions", false, Arrays.asList(
            "Whether the panel may kick players, change their game mode or teleport them.",
            "面板是否可以踢出玩家、修改他们的游戏模式或传送他们。"
    )),
    /**
     * Banning players and lifting bans from the panel, in the server's own player ban list.
     *
     * @since 7.11.0
     */
    PLAYER_BANS("player-bans", false, Arrays.asList(
            "Whether the panel may ban players and lift bans in the server's own ban list. Reading the list follows monitoring.",
            "面板是否可以在服务器自带的封禁名单中封禁与解封玩家。查看名单由 monitoring 控制。"
    )),
    /**
     * Changing and saving worlds from the panel; reading them follows {@link #MONITORING}.
     *
     * @since 7.11.0
     */
    WORLD_SETTINGS("world-settings", false, Arrays.asList(
            "Whether the panel may change a world's game rules, difficulty, PvP, time and weather, and save a world.",
            "面板是否可以修改世界的游戏规则、难度、PvP、时间与天气，以及保存世界。"
    )),
    /**
     * Changing and starting scheduled tasks from the panel; reading them follows {@link #MONITORING}, and saved tasks
     * keep running while this is off.
     *
     * @since 7.12.0
     */
    SCHEDULE("schedule", false, Arrays.asList(
            "Whether the panel may create, change, delete and start scheduled tasks. Existing tasks keep running while this is off.",
            "面板是否可以新建、修改、删除和手动运行定时任务。关闭后，已有的任务照常运行。"
    )),

    /**
     * The D-10 sentinel for protocol-level and echo messages that carry no operator-facing policy.
     * Never written to config.yml and never gated — {@link #isEnabled()} always returns
     * {@code true} without touching config.
     */
    NONE(null, true, Collections.emptyList());

    private final String configKey;
    private final boolean defaultEnabled;
    private final List<String> commentLines;

    Capability(String configKey, boolean defaultEnabled, List<String> commentLines) {
        this.configKey = configKey;
        this.defaultEnabled = defaultEnabled;
        this.commentLines = Collections.unmodifiableList(commentLines);
    }

    /**
     * The literal config-key prefix every capability lives under in {@code config.yml}.
     *
     * @return {@code "ultipanel.capabilities."}
     */
    public static String configBasePath() {
        return "ultipanel.capabilities.";
    }

    /**
     * This capability's config key suffix (e.g. {@code "commands"}).
     *
     * @return the config key suffix, or {@code null} for {@link #NONE}
     */
    public String getConfigKey() {
        return configKey;
    }

    /**
     * The D-08 shipped default this capability resolves to when its key is absent from
     * {@code config.yml}.
     *
     * @return the shipped default
     */
    public boolean getDefaultEnabled() {
        return defaultEnabled;
    }

    /**
     * The explanatory comment lines the capability migration attaches when it writes this key for
     * the first time. English first with Chinese as supplement.
     *
     * @return an unmodifiable list of comment lines
     */
    public List<String> getCommentLines() {
        return commentLines;
    }

    /**
     * The full dotted config path for this capability.
     *
     * @return e.g. {@code "ultipanel.capabilities.commands"}
     */
    public String getConfigPath() {
        return configBasePath() + configKey;
    }

    /**
     * Whether this capability is currently enabled.
     * <p>
     * Never throws and never propagates a config-read failure — modelled on
     * {@code ErrorReportCollector.loadConfiguration()}'s try/catch shape. When
     * {@link UltiTools#getInstance()} is {@code null} or its config is unavailable, this returns
     * the constant's own {@link #getDefaultEnabled()} rather than a swallowed
     * {@code NullPointerException}, so a test harness without a live config sees shipped
     * behaviour. Not cached — the operator may reload config.
     *
     * @return {@code true} if this capability is enabled
     */
    public boolean isEnabled() {
        if (this == NONE) {
            return true;
        }
        try {
            UltiTools instance = UltiTools.getInstance();
            if (instance == null) {
                return defaultEnabled;
            }
            return instance.getConfig().getBoolean(getConfigPath(), defaultEnabled);
        } catch (Exception e) {
            return defaultEnabled;
        }
    }

    /**
     * A refusal sentence for a capability whose gate an operator CAN change through configuration.
     * Names the exact key and file, per D-05/D-13/D-17. This and {@link #nonConfigurableRefusal}
     * are the single source of refusal wording for the whole phase — callers must not format their
     * own refusal strings.
     *
     * @param configKey the full dotted config path that would flip this refusal
     * @return the refusal sentence
     */
    public static String configurableRefusal(String configKey) {
        return "Blocked by policy — edit '" + configKey
                + "' in plugins/UltiTools/config.yml to change this.";
    }

    /**
     * A refusal sentence for a restriction no configuration can lift. States plainly that it
     * cannot be changed, per D-17's requirement that the two refusal causes never collapse into
     * one sentence.
     *
     * @param reason why the restriction exists
     * @return the refusal sentence
     */
    public static String nonConfigurableRefusal(String reason) {
        return "Blocked — " + reason + ". This restriction cannot be changed through configuration.";
    }

    /**
     * This capability's own refusal message, naming its config path.
     *
     * @return the refusal sentence produced by {@link #configurableRefusal(String)} for this
     *         capability's own config path
     */
    public String refusalMessage() {
        return configurableRefusal(getConfigPath());
    }
}
