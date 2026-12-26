<!-- 本文件由 pnpm --filter @ulticloud/contracts generate 生成，勿手改 -->
# UltiCloud 协议 v2 契约 2.5.1

插件（UltiTools 框架）↔ 实时网关的插件通道、网关 ↔ 浏览器工作台的浏览器通道，以及插件与 CLI 调用的 REST 接口。源头是 `packages/contracts/src`（zod）；本目录的 JSON Schema、夹具与本文档都由它生成。

## 1. 版本与同步方法

- 契约版本 `contractVersion` = `2.5.1`（`protocol.CONTRACT_VERSION`），与包版本无关。主版本跟协议号；新增类型或字段 = 次版本；只改文档或夹具 = 修订版本；v3 才升主版本。
- 已交给框架的版本登记在 `generated/protocol/v2/RELEASES.json` 的 `frozen`（版本 → 该版本 `MANIFEST.json` 文件的 SHA-256）。已冻结的版本目录不可再变；内容要变必须先升 `CONTRACT_VERSION`。
- 框架把 `generated/protocol/v2/<版本>/` 整个目录（`schemas/`、`fixtures/`、`PROTOCOL.md`、`MANIFEST.json`）vendor 到自己的仓库，在锁文件里记 `{ contractVersion, manifestSha256, sourceCommit }`；CI 重算全部文件的 SHA-256 与 `MANIFEST.json` 比对，再拿 `MANIFEST.json` 的 SHA-256 与锁文件比对。只 vendor 已冻结的版本。

## 2. 夹具布局

- `fixtures/agent/<type>/valid/<name>.json`：完整的插件通道信封（裸帧）。
- `fixtures/agent/<type>/invalid/<name>.json`：`{ "expect": "invalid_message" | "unsupported_type", "why": "…", "frame": { … } }`。
- `fixtures/browser/<type>/{valid,invalid}/<name>.json`：同上，帧为浏览器平铺帧。
- `fixtures/agent/_unknown/invalid/auth-complete.json`：未注册类型（v1 死消息），期望 `unsupported_type`。
- `fixtures/agent-rest/<operation>/<request|response|error>/valid/<name>.json`：裸 body；`…/invalid/<name>.json`：`{ "expect": "invalid", "why": "…", "body": { … } }`。response 与 error 的文件名以 HTTP 状态开头（`200-…`、`426-…`）选对应 schema；没有状态前缀的反例必须被该部分所有 schema 拒收。
- `fixtures/file-chunk-check.json`：运行时检查 `file-chunk` 的金标准用例。`data` 是块的内容，或用 `rawBytes` 表示这么多个 0 字节编码后的内容；不合格的带 `why`，`interface` 说明接口自己能不能发现。同样都符合 schema。
- `fixtures/schedule-task-check.json`：运行时检查 `schedule-task` 的金标准用例（`task` → `valid`，不合格的带 `why`）。这些任务都符合 schema，合不合格只能由代码判断；接口与框架都要全部通过。
- `fixtures/legacy-uuid-canonicalization.json`：`canonicalLegacyUuid` 的金标准用例（`input` → `expected`，含规则原文）。旧服务器 UUID 规范化：不是字符串 → null；去首尾 U+0000–U+0020（同 Java `String.trim()`）；若长于 36 且前 36 个字符是 8-4-4-4-12 的十六进制 UUID，只留这 36 个；去掉所有 `-`；转小写；恰好 32 位 `[0-9a-f]` 才有结果，否则 null。

## 3. 信封

插件通道：`{ v: 2, id: ULID, type, ts: 毫秒时间戳, replyTo?: ULID, payload }`，strict（顶层出现 `seq`、`serverId` 等未知字段即拒收）。关联键一律是信封 `id`/`replyTo`；信封没有 `seq`，只有接受了 `on-demand` 的连接上，日志行与玩家进出的 payload 里有插件编的 `seq`（语义 on-demand-seq）。

| replyTo 规则 | 含义 | 类型 |
|---|---|---|
| required | 信封必须带 replyTo（指向请求的 id） | `welcome`, `credential.rotate.ack`, `command.ack`, `command.result`, `server.power.result`, `snapshot.request.result`, `op.progress`, `files.list.result`, `files.read.result`, `files.write.result`, `files.delete.result`, `files.create.result`, `files.move.result`, `files.copy.result`, `config.tree.result`, `config.entries.result`, `config.update.result`, `properties.get.result`, `properties.update.result`, `backups.list.result`, `backups.create.result`, `backups.restore.result`, `backups.delete.result`, `player.action.result`, `module.response`, `player.link.created`, `player.link.completed`, `player.link.completed.result`, `player.link.expired`, `upm.pending.list.result`, `upm.pending.revoke.result`, `history.request.result`, `command.complete.result`, `server.info.result`, `server.scan.result`, `players.search.result`, `players.get.result`, `bans.list.result`, `bans.add.result`, `bans.remove.result`, `world.settings.get.result`, `world.settings.update.result`, `world.save.result`, `files.download.open.result`, `files.download.chunk.result`, `files.upload.open.result`, `files.upload.chunk.result`, `files.upload.commit.result`, `files.transfer.abort.result`, `schedule.list.result`, `schedule.save.result`, `schedule.delete.result`, `schedule.run.result` |
| forbidden | 信封不能带 replyTo（schema 里没有这个属性，strict 即拒收） | `hello`, `settings.changed`, `ack`, `outbox.overflow`, `credential.rotate`, `command.execute`, `server.power`, `player.join`, `player.leave`, `player.command`, `error.report`, `status`, `players.snapshot`, `plugins.snapshot`, `worlds.snapshot`, `snapshot.request`, `log.lines`, `files.list`, `files.read`, `files.write`, `files.delete`, `files.create`, `files.move`, `files.copy`, `config.tree`, `config.entries`, `config.update`, `properties.get`, `properties.update`, `backups.list`, `backups.create`, `backups.restore`, `backups.delete`, `player.action`, `module.request`, `player.link.create`, `upm.pending.list`, `upm.pending.revoke`, `watch.set`, `history.request`, `stats.hourly`, `command.complete`, `server.info`, `server.scan`, `players.search`, `players.get`, `bans.list`, `bans.add`, `bans.remove`, `world.settings.get`, `world.settings.update`, `world.save`, `files.download.open`, `files.download.chunk`, `files.upload.open`, `files.upload.chunk`, `files.upload.commit`, `files.transfer.abort`, `schedule.list`, `schedule.save`, `schedule.delete`, `schedule.run` |
| optional | 可带可不带 | `error` |

浏览器通道：平铺帧 `{ type, …该类型的字段 }`，没有 `v`、`id`、`ts`、`replyTo`、`payload`；数据帧带 `stream`，有序流的数据帧另带 `seq`。

## 4. 消息表

### 插件通道

The module id declared in protocol capabilities (`modules:<id>@…`) and `error.report.moduleName` is the catalogue module's lower-case `identifier`. In contrast, `plugins.snapshot[].name` is free text, not a catalogue key.

For `error.report.moduleName` this is what the framework sends: the lower-case identifier, or `null`. The schema does not enforce the form; it accepts any text of 1 to 64 characters, so a receiver must not rely on it.

| 类型 | 方向 | 类别 | replyTo | 可能的回复 | ackFirst | 可靠 | 所需能力 | 说明 | schema |
|---|---|---|---|---|---|---|---|---|---|
| `hello` | up | control | forbidden | `welcome` |  |  | — | 插件连接后的第一帧：框架版本、协议号、声明的能力与服主开关（没有 resume）。 | [schema](schemas/agent/hello.schema.json) |
| `settings.changed` | up | control | forbidden | — |  |  | — | 服主改了框架配置（例如打开电源动作）后立即上报，不必重连。 | [schema](schemas/agent/settings.changed.schema.json) |
| `welcome` | down | control | required | — |  |  | — | 网关的握手回复：公开 serverId、接受的能力（与 hello 的交集）、本连接的限额与服务器时间；每条连接只发一次。 | [schema](schemas/agent/welcome.schema.json) |
| `ack` | down | control | forbidden | — |  |  | — | 网关批量确认已收到的可靠事件（按信封 id）；插件收到才从 outbox 删除。 | [schema](schemas/agent/ack.schema.json) |
| `error` | both | control | optional | — |  |  | — | 通用错误；回复某个请求时带信封 replyTo（唯一一个 replyTo 可选的类型）。 | [schema](schemas/agent/error.schema.json) |
| `outbox.overflow` | up | control | forbidden | — |  |  | — | 插件报告 outbox 满时丢掉的可靠事件数（自上次发出以来）；网关不 ack 它。 | [schema](schemas/agent/outbox.overflow.schema.json) |
| `credential.rotate` | down | control | forbidden | `credential.rotate.ack` |  |  | — | 网关下发新凭据；当前连接继续使用，下次连接才用新凭据。 | [schema](schemas/agent/credential.rotate.schema.json) |
| `credential.rotate.ack` | up | control | required | — |  |  | — | 插件把新凭据原子写盘之后才回；网关收到即作废旧凭据。 | [schema](schemas/agent/credential.rotate.ack.schema.json) |
| `command.execute` | down | result | forbidden | `command.ack`, `command.result` | 是 |  | `commands` | 下发一条控制台命令（命令编号 = 信封 id）；经命令封锁表检查。 | [schema](schemas/agent/command.execute.schema.json) |
| `command.ack` | up | result | required | — |  |  | — | 收到即回、执行之前：确认一条执行前确认类请求（命令、电源、回档）。 | [schema](schemas/agent/command.ack.schema.json) |
| `command.result` | up | result | required | — |  |  | — | 命令执行结果：发给命令执行者的真实输出行；超过 commandOutputMaxBytes 时截断并置 truncated。formatted 是同一份输出带格式的版本（见 command-formatted）。 | [schema](schemas/agent/command.result.schema.json) |
| `server.power` | down | result | forbidden | `command.ack`, `server.power.result` | 是 |  | `power` | 结构化的关机或重启，不经命令封锁表（v1 默认封锁表含 stop、restart）。是否允许由服主决定：面板侧只有服主能调；插件侧要服主在框架配置里打开电源动作（默认关闭，经 hello.settings 与 settings.changed 上报）。能力 power 只表示框架支持。 | [schema](schemas/agent/server.power.schema.json) |
| `server.power.result` | up | result | required | — |  |  | — | 电源动作的结果，在开始关服之前发出；电源动作没在框架配置里打开时回 power_disabled。 | [schema](schemas/agent/server.power.result.schema.json) |
| `player.join` | up | event | forbidden | — |  | 是 | `events:players` | 玩家进服（可靠事件：进 outbox，等网关 ack）。接受了 on-demand 的连接改为只在被观看时发、必须带 seq、不进 outbox 也不等 ack。 | [schema](schemas/agent/player.join.schema.json) |
| `player.leave` | up | event | forbidden | — |  | 是 | `events:players` | 玩家离服，被踢也算；可靠性与 on-demand 下的不同同 player.join。 | [schema](schemas/agent/player.leave.schema.json) |
| `player.command` | up | log | forbidden | — |  |  | `events:commands` | 玩家执行了某个命令：只有命令名（取第一个词、去掉开头的 / 与命名空间前缀、转小写），参数结构上不能上云（protocol-v2-decisions f）。 | [schema](schemas/agent/player.command.schema.json) |
| `error.report` | up | event | forbidden | — |  |  | `errors` | 错误报告（不可靠）：occurrences 是自上次上报以来的次数；trigger.detail、message、stackTrace 中已登记敏感命令的参数在源头替换为 ***（与上云日志同一规则，用户决定第 27 条）；moduleName 为 null 表示框架自身。 | [schema](schemas/agent/error.report.schema.json) |
| `status` | up | telemetry | forbidden | — |  |  | `telemetry` | 服务器状态，每 statusIntervalMs 一次；= FE ServerStatus 去掉 asOf（网关用信封 ts 推出）；tps 取 1 分钟值；performance 是最近一分钟的负载（见 performance-values）。 | [schema](schemas/agent/status.schema.json) |
| `players.snapshot` | up | telemetry | forbidden | — |  |  | `telemetry` | 在线玩家快照，变化时最多每 playersSnapshotMinIntervalMs 一次。 | [schema](schemas/agent/players.snapshot.schema.json) |
| `plugins.snapshot` | up | telemetry | forbidden | — |  |  | `telemetry` | 插件列表快照，welcome 后一次、变化时与被请求时再发；details 是作者、网站与依赖，notLoaded 是放在插件目录里却没加载的文件（见 plugin-details）。 | [schema](schemas/agent/plugins.snapshot.schema.json) |
| `worlds.snapshot` | up | telemetry | forbidden | — |  |  | `telemetry` | 世界列表快照，welcome 后一次、变化时与被请求时再发。 | [schema](schemas/agent/worlds.snapshot.schema.json) |
| `snapshot.request` | down | result | forbidden | `snapshot.request.result` |  |  | `telemetry` | 面板要求刷新快照（FE §6.3 刷新、§6.4 重新加载列表）。 | [schema](schemas/agent/snapshot.request.schema.json) |
| `snapshot.request.result` | up | result | required | — |  |  | — | 插件先推所请求的快照，再回本结果。 | [schema](schemas/agent/snapshot.request.result.schema.json) |
| `log.lines` | up | log | forbidden | — |  |  | `logs` | 一批控制台日志行；已登记敏感命令的参数在源头替换为 ***；单行字节、每批行数与速率按 RUNTIME_CHECKS log-line-bytes、log-batch-lines、log-rate。接受了 on-demand 的连接只在被观看时发，且每行必须带 seq；没接受的连接不得带 seq。 | [schema](schemas/agent/log.lines.schema.json) |
| `op.progress` | up | result | required | — |  |  | — | 长操作的进度（replyTo 指向请求）；同一请求可多次发送。 | [schema](schemas/agent/op.progress.schema.json) |
| `files.list` | down | result | forbidden | `files.list.result` |  |  | `files:read` | 列出一个目录（"" 为服务器根，只列可编辑根目录）。 | [schema](schemas/agent/files.list.schema.json) |
| `files.list.result` | up | result | required | — |  |  | — | 目录列表；超过 2000 项时截断并置 truncated。 | [schema](schemas/agent/files.list.result.schema.json) |
| `files.read` | down | result | forbidden | `files.read.result` |  |  | `files:read` | 读一个文本文件。 | [schema](schemas/agent/files.read.schema.json) |
| `files.read.result` | up | result | required | — |  |  | — | 文件内容、version（原始字节的 SHA-256）与 sizeBytes；过大、非 UTF-8 或含控制字符回 file_not_editable。 | [schema](schemas/agent/files.read.result.schema.json) |
| `files.write` | down | result | forbidden | `files.write.result` |  |  | `files:write` | 覆盖一个已存在的文件；baseVersion 必填，插件在同一把锁内原子比较，不符回 file_changed。 | [schema](schemas/agent/files.write.schema.json) |
| `files.write.result` | up | result | required | — |  |  | — | 写入结果与新的 version。 | [schema](schemas/agent/files.write.result.schema.json) |
| `files.delete` | down | result | forbidden | `files.delete.result` |  |  | `files:delete` | 删除一个文件（不删目录）。 | [schema](schemas/agent/files.delete.schema.json) |
| `files.delete.result` | up | result | required | — |  |  | — | 删除结果。 | [schema](schemas/agent/files.delete.result.schema.json) |
| `files.create` | down | result | forbidden | `files.create.result` |  |  | `files:manage` | 新建一个空文件或一个目录；目标已存在时拒绝。 | [schema](schemas/agent/files.create.schema.json) |
| `files.create.result` | up | result | required | — |  |  | — | 新建的文件或目录。 | [schema](schemas/agent/files.create.result.schema.json) |
| `files.move` | down | result | forbidden | `files.move.result` |  |  | `files:manage` | 改名或移动一个文件（不支持目录）；目标已存在时拒绝。 | [schema](schemas/agent/files.move.schema.json) |
| `files.move.result` | up | result | required | — |  |  | — | 改名后的文件。 | [schema](schemas/agent/files.move.result.schema.json) |
| `files.copy` | down | result | forbidden | `files.copy.result` |  |  | `files:manage` | 复制一个文件（不支持目录）；目标已存在时拒绝。 | [schema](schemas/agent/files.copy.schema.json) |
| `files.copy.result` | up | result | required | — |  |  | — | 复制出来的文件。 | [schema](schemas/agent/files.copy.result.schema.json) |
| `config.tree` | down | result | forbidden | `op.progress`, `config.tree.result` |  |  | `config:read` | 读配置文件树（服务器 → 插件 → 文件）；读取期间可多次回 op.progress（FE §D-17）。 | [schema](schemas/agent/config.tree.schema.json) |
| `config.tree.result` | up | result | required | — |  |  | — | 配置文件树。 | [schema](schemas/agent/config.tree.result.schema.json) |
| `config.entries` | down | result | forbidden | `config.entries.result` |  |  | `config:read` | 读一个配置文件的可编辑条目。 | [schema](schemas/agent/config.entries.schema.json) |
| `config.entries.result` | up | result | required | — |  |  | — | 配置条目与 version（原始字节的 SHA-256）。 | [schema](schemas/agent/config.entries.result.schema.json) |
| `config.update` | down | result | forbidden | `config.update.result` |  |  | `config:write` | 只交改动的键；插件在同一把锁内比较 baseVersion，不符回 file_changed。 | [schema](schemas/agent/config.update.schema.json) |
| `config.update.result` | up | result | required | — |  |  | — | 全部键成功 → ok；部分或全部键校验失败 → partial（失败的键 ok: false 带 message，成功的键已写入；一个都没成功时文件与 version 不变）；整体失败（冲突、路径、权限、解析）→ error。P3 映射 FE outcome：成功键数 = 全部 → saved，> 0 → partial，= 0 → failed。 | [schema](schemas/agent/config.update.result.schema.json) |
| `properties.get` | down | result | forbidden | `properties.get.result` |  |  | `properties:read` | 读 server.properties 的 14 个常用项。 | [schema](schemas/agent/properties.get.schema.json) |
| `properties.get.result` | up | result | required | — |  |  | — | 当前值（按键带类型）、可写键列表（不含 online-mode、white-list，前端据此显示只读）与 version。 | [schema](schemas/agent/properties.get.result.schema.json) |
| `properties.update` | down | result | forbidden | `properties.update.result` |  |  | `properties:write` | 只改 12 个可写键；正版验证与白名单按用户决定第 15 条不开放远程修改。 | [schema](schemas/agent/properties.update.schema.json) |
| `properties.update.result` | up | result | required | — |  |  | — | 逐键结果，语义同 config.update.result。 | [schema](schemas/agent/properties.update.result.schema.json) |
| `backups.list` | down | result | forbidden | `backups.list.result` |  |  | `backups` | 列出备份（也承担 FE 的备份详情）。 | [schema](schemas/agent/backups.list.schema.json) |
| `backups.list.result` | up | result | required | — |  |  | — | 备份列表。 | [schema](schemas/agent/backups.list.result.schema.json) |
| `backups.create` | down | result | forbidden | `op.progress`, `backups.create.result` |  |  | `backups` | 开始一次备份；进度用 op.progress 上报。 | [schema](schemas/agent/backups.create.schema.json) |
| `backups.create.result` | up | result | required | — |  |  | — | 创建结果（备份对象）。 | [schema](schemas/agent/backups.create.result.schema.json) |
| `backups.restore` | down | result | forbidden | `command.ack`, `backups.restore.result` | 是 |  | `backups` | 回档（会重启服务器）：执行前确认类请求，按信封 id 去重，防止重复收到时反复回档；网关不重发没确认的回档（见 command-redelivery）。 | [schema](schemas/agent/backups.restore.schema.json) |
| `backups.restore.result` | up | result | required | — |  |  | — | 回档结果，在开始关服之前发出。 | [schema](schemas/agent/backups.restore.result.schema.json) |
| `backups.delete` | down | result | forbidden | `backups.delete.result` |  |  | `backups` | 删除一个备份。 | [schema](schemas/agent/backups.delete.schema.json) |
| `backups.delete.result` | up | result | required | — |  |  | — | 删除结果。 | [schema](schemas/agent/backups.delete.result.schema.json) |
| `player.action` | down | result | forbidden | `player.action.result` |  |  | `players:actions` | 踢出、改游戏模式、传送（到在线玩家或到世界坐标）。 | [schema](schemas/agent/player.action.schema.json) |
| `player.action.result` | up | result | required | — |  |  | — | 玩家动作结果：被操作的玩家或目标玩家不在线回 player_not_online，传送到坐标时世界不存在回 world_not_found。 | [schema](schemas/agent/player.action.result.schema.json) |
| `module.request` | down | result | forbidden | `module.response` |  |  | `modules:<module>@<X.Y.Z>` | 面板对某个模块的请求；actor 由网关填（谁发起的）。 | [schema](schemas/agent/module.request.schema.json) |
| `module.response` | up | result | required | — |  |  | — | 模块的回复：data 是任意 JSON（序列化后受 maxFrameBytes 约束）；没有响应者回 module_not_found，响应者超时回 deadline_exceeded。 | [schema](schemas/agent/module.response.schema.json) |
| `player.link.create` | up | result | forbidden | `player.link.created`, `player.link.completed`, `player.link.expired` |  |  | `link` | 玩家在游戏里输入 /panel：插件申请一个链接；offeredProofs 是插件这一侧能支持的身份证明方式。 | [schema](schemas/agent/player.link.create.schema.json) |
| `player.link.created` | down | result | required | — |  |  | — | 链接已生成：url 给玩家点开；expiresAt = 签发时刻 + playerLinkTtlSeconds（600 秒），一次性使用；acceptedProofs 是网关结合网页账号状态后实际允许的方式。link_not_permitted 见语义 ㉔。 | [schema](schemas/agent/player.link.created.schema.json) |
| `player.link.completed` | down | event | required | `player.link.completed.result` |  |  | — | 链接完成（replyTo 指向那次 player.link.create）。provisionGameAccount 为 true 时插件侧必须为该玩家建游戏账号（网页新注册恒为 true；上次建号失败后重新 /panel 时 linked_web_account 也为 true）。至少一次投递：网关在收到回执前每次 welcome 后用同一信封 id 重投，最长 24 小时；插件按 id 去重并重发记下的回执。 | [schema](schemas/agent/player.link.completed.schema.json) |
| `player.link.completed.result` | up | result | required | — |  |  | — | 插件对每一条 player.link.completed 的回执（没要求建号时回 ok + not_requested）；网关以此判断事件已送达，网页据此显示建号结果。auth_plugin_unavailable 只用于没有可用的登录插件；服务器自身规则拒绝建号（同 IP 注册上限、名字被封禁、注册关闭）回 registration_rejected。 | [schema](schemas/agent/player.link.completed.result.schema.json) |
| `player.link.expired` | down | event | required | — |  |  | — | 链接过期、被取消或被拒（replyTo 指向那次 player.link.create）；只是提示，至多一次投递。 | [schema](schemas/agent/player.link.expired.schema.json) |
| `upm.pending.list` | down | result | forbidden | `upm.pending.list.result` |  |  | `upm:pending` | 列出等待重启生效的模块变更与本次启动的应用结果。 | [schema](schemas/agent/upm.pending.list.schema.json) |
| `upm.pending.list.result` | up | result | required | — |  |  | — | 待生效变更清单与上次启动结果。框架保证整帧不超过 maxFrameBytes：放不下时从末尾丢弃 entries，直到放得下。truncated 为 true 表示 entries 或 lastStart 至少有一个因条数上限或帧大小上限被截断。 | [schema](schemas/agent/upm.pending.list.result.schema.json) |
| `upm.pending.revoke` | down | result | forbidden | `upm.pending.revoke.result` |  |  | `upm:pending` | 撤销一项待生效变更；revision 必须等于该项当前的修订号（正在下载的项为 null），不符时不撤销。actor 由网关填。revision 不符返回 pending_changed；id 不存在返回 pending_not_found；needs_operator / in_progress / failed 状态返回 pending_not_revocable；删除记录写盘失败返回 write_denied。 | [schema](schemas/agent/upm.pending.revoke.schema.json) |
| `upm.pending.revoke.result` | up | result | required | — |  |  | — | 撤销结果；成功时带回被撤销的那一项（撤销前的样子）。 | [schema](schemas/agent/upm.pending.revoke.result.schema.json) |
| `watch.set` | down | control | forbidden | — |  |  | `on-demand` | 声明当前要上传什么：start 开始、改档或续期，整份替换上一份；stop 立即停止。没有回复。ttlSeconds 从插件收到时起算，到期没续插件自己停；snapshots 为 true 时立即补发 status 与三种快照（见 on-demand-watch）。 | [schema](schemas/agent/watch.set.schema.json) |
| `history.request` | down | result | forbidden | `history.request.result` |  |  | `on-demand` | 读插件本机保存的一页历史：日志、玩家进出（按 seq 翻页）或分钟曲线（按时间翻页）；没有人观看时也能读。 | [schema](schemas/agent/history.request.schema.json) |
| `history.request.result` | up | result | required | — |  |  | — | 一页历史，条目一律升序；整帧不超过 maxFrameBytes，装不下就少装并置 hasMore: true（见 on-demand-history）。 | [schema](schemas/agent/history.request.result.schema.json) |
| `stats.hourly` | up | event | forbidden | — |  | 是 | `on-demand` | 已结束的整点小时的统计；网关 ack 之后插件才删，没 ack 的在下次 welcome 之后补发；网关按 hourStart 去重（见 on-demand-hourly）。 | [schema](schemas/agent/stats.hourly.schema.json) |
| `command.complete` | down | result | forbidden | `command.complete.result` |  |  | `commands:complete` | 问一条没打完的命令可以怎么补；input 是光标左边的文字，可能含密码，两端都不得记录（见 command-complete）。 | [schema](schemas/agent/command.complete.schema.json) |
| `command.complete.result` | up | result | required | — |  |  | — | 补全建议：选中一条时，用它替换 input 里从 start（按 UTF-16 码元计）到末尾的部分；没有建议时列表为空。 | [schema](schemas/agent/command.complete.result.schema.json) |
| `server.info` | down | result | forbidden | `server.info.result` |  |  | `server:info` | 读 Java、操作系统、处理器与服务端软件；一次开服期间不变，网关在同一条连接内复用。 | [schema](schemas/agent/server.info.schema.json) |
| `server.info.result` | up | result | required | — |  |  | — | 服务器信息；不含 Java 启动参数（见 server-info）。 | [schema](schemas/agent/server.info.result.schema.json) |
| `server.scan` | down | result | forbidden | `op.progress`, `server.scan.result` |  |  | `server:scan` | 数一遍已加载区块里的实体与方块实体，找出最多的区块；扫描途中可发 op.progress。 | [schema](schemas/agent/server.scan.schema.json) |
| `server.scan.result` | up | result | required | — |  |  | — | 扫描结果；没扫完也回，complete 为 false（见 server-scan）。 | [schema](schemas/agent/server.scan.result.schema.json) |
| `players.search` | down | result | forbidden | `players.search.result` |  |  | `players:directory` | 读一页玩家名册，可按名字查找、筛选和排序。 | [schema](schemas/agent/players.search.schema.json) |
| `players.search.result` | up | result | required | — |  |  | — | 一页名册；indexing 为 true 时名册还在建，结果可能不全。 | [schema](schemas/agent/players.search.result.schema.json) |
| `players.get` | down | result | forbidden | `players.get.result` |  |  | `players:directory` | 读一名玩家的详情。 | [schema](schemas/agent/players.get.schema.json) |
| `players.get.result` | up | result | required | — |  |  | — | 玩家详情：名册的全部字段，加游玩时长、统计、延迟和封禁。 | [schema](schemas/agent/players.get.result.schema.json) |
| `bans.list` | down | result | forbidden | `bans.list.result` |  |  | `players:bans` | 读一页封禁名单；query 按名字查找。 | [schema](schemas/agent/bans.list.schema.json) |
| `bans.list.result` | up | result | required | — |  |  | — | 封禁名单；writable 与 setting 说明能不能从面板封禁和解封、由哪个配置项决定（见 feature-writable）。 | [schema](schemas/agent/bans.list.result.schema.json) |
| `bans.add` | down | result | forbidden | `bans.add.result` |  |  | `players:bans` | 封禁一名玩家，在线或离线都可以；expiresAt 为 null 表示永久。 | [schema](schemas/agent/bans.add.schema.json) |
| `bans.add.result` | up | result | required | — |  |  | — | 生效的封禁，以及有没有把在线的玩家移出。 | [schema](schemas/agent/bans.add.result.schema.json) |
| `bans.remove` | down | result | forbidden | `bans.remove.result` |  |  | `players:bans` | 解除封禁。 | [schema](schemas/agent/bans.remove.schema.json) |
| `bans.remove.result` | up | result | required | — |  |  | — | 解封结果。 | [schema](schemas/agent/bans.remove.result.schema.json) |
| `world.settings.get` | down | result | forbidden | `world.settings.get.result` |  |  | `worlds:settings` | 读一个世界的规则、难度、PvP、时间和天气。 | [schema](schemas/agent/world.settings.get.schema.json) |
| `world.settings.get.result` | up | result | required | — |  |  | — | 世界设置；rules 是这台服务器除 PvP 外的全部规则；time、weather 为 null 表示这个世界没有这一项。 | [schema](schemas/agent/world.settings.get.result.schema.json) |
| `world.settings.update` | down | result | forbidden | `world.settings.update.result` |  |  | `worlds:settings` | 修改一个世界的若干设置，逐项给结果。 | [schema](schemas/agent/world.settings.update.schema.json) |
| `world.settings.update.result` | up | result | required | — |  |  | — | 与 changes 同序同长；全部成功 → ok，有任何一项被拒 → partial，被拒的保留旧值。 | [schema](schemas/agent/world.settings.update.result.schema.json) |
| `world.save` | down | result | forbidden | `world.save.result` |  |  | `worlds:settings` | 立即保存一个世界。 | [schema](schemas/agent/world.save.schema.json) |
| `world.save.result` | up | result | required | — |  |  | — | 保存结果。 | [schema](schemas/agent/world.save.result.schema.json) |
| `files.download.open` | down | result | forbidden | `files.download.open.result` |  |  | `files:transfer` | 开始下载一个文件；内容以这一刻为准。 | [schema](schemas/agent/files.download.open.schema.json) |
| `files.download.open.result` | up | result | required | — |  |  | — | 传输编号、文件的字节数与 SHA-256。 | [schema](schemas/agent/files.download.open.result.schema.json) |
| `files.download.chunk` | down | result | forbidden | `files.download.chunk.result` |  |  | `files:transfer` | 要一块内容，index 从 0 起；同一块可以重复要。 | [schema](schemas/agent/files.download.chunk.schema.json) |
| `files.download.chunk.result` | up | result | required | — |  |  | — | 这一块的原始字节，base64 编码。 | [schema](schemas/agent/files.download.chunk.result.schema.json) |
| `files.upload.open` | down | result | forbidden | `files.upload.open.result` |  |  | `files:transfer` | 开始上传一个文件；目标已存在时拒绝。 | [schema](schemas/agent/files.upload.open.schema.json) |
| `files.upload.open.result` | up | result | required | — |  |  | — | 传输编号；此时服务器上还没有这个文件。 | [schema](schemas/agent/files.upload.open.result.schema.json) |
| `files.upload.chunk` | down | result | forbidden | `files.upload.chunk.result` |  |  | `files:transfer` | 发一块内容；按顺序发，只能重发刚发过的那一块。 | [schema](schemas/agent/files.upload.chunk.schema.json) |
| `files.upload.chunk.result` | up | result | required | — |  |  | — | 这一块已收下。 | [schema](schemas/agent/files.upload.chunk.result.schema.json) |
| `files.upload.commit` | down | result | forbidden | `files.upload.commit.result` |  |  | `files:transfer` | 块已发完，核对长度与 SHA-256 后让文件出现在目标路径；不论成败，这次传输都结束。 | [schema](schemas/agent/files.upload.commit.schema.json) |
| `files.upload.commit.result` | up | result | required | — |  |  | — | 上传好的文件。 | [schema](schemas/agent/files.upload.commit.result.schema.json) |
| `files.transfer.abort` | both | control | forbidden | `files.transfer.abort.result` |  |  | `files:transfer` | 放弃一次上传或下载，或在下载收齐后释放名额；双方都能发。 | [schema](schemas/agent/files.transfer.abort.schema.json) |
| `files.transfer.abort.result` | both | control | required | — |  |  | — | 已放弃；传输早就不在时也是 ok。 | [schema](schemas/agent/files.transfer.abort.result.schema.json) |
| `schedule.list` | down | result | forbidden | `schedule.list.result` |  |  | `schedule` | 读全部计划任务。 | [schema](schemas/agent/schedule.list.schema.json) |
| `schedule.list.result` | up | result | required | — |  |  | — | 全部计划任务、服务器的时区，以及任务要用到的几个开关现在的状态。 | [schema](schemas/agent/schedule.list.result.schema.json) |
| `schedule.save` | down | result | forbidden | `schedule.save.result` |  |  | `schedule` | 新建（id 为 null）或整份替换一个任务；revision 是读到的修订号，不符时不保存。 | [schema](schemas/agent/schedule.save.schema.json) |
| `schedule.save.result` | up | result | required | — |  |  | — | 保存后的修订号与任务编号。 | [schema](schemas/agent/schedule.save.result.schema.json) |
| `schedule.delete` | down | result | forbidden | `schedule.delete.result` |  |  | `schedule` | 删除一个任务；revision 不符时不删除。 | [schema](schemas/agent/schedule.delete.schema.json) |
| `schedule.delete.result` | up | result | required | — |  |  | — | 删除后的修订号。 | [schema](schemas/agent/schedule.delete.result.schema.json) |
| `schedule.run` | down | result | forbidden | `schedule.run.result` |  |  | `schedule` | 立即运行一个任务，停用的也可以。 | [schema](schemas/agent/schedule.run.schema.json) |
| `schedule.run.result` | up | result | required | — |  |  | — | 开始了没有；开始执行就回答，不等跑完，结果看 lastRun。没开始时 reason 说明原因。 | [schema](schemas/agent/schedule.run.result.schema.json) |

**受能力约束的可选字段**：后来加进原有消息的字段。只有双方都有对应能力名时，发送方才可以带；没有就必须去掉，否则旧的一方拒收整帧。

| 类型 | payload 里的字段 | 所需能力 |
|---|---|---|
| `command.result` | `data.formatted` | `commands:formatted` |
| `status` | `performance` | `telemetry:performance` |
| `plugins.snapshot` | `plugins[].details` | `telemetry:plugin-details` |
| `plugins.snapshot` | `notLoaded` | `telemetry:plugin-details` |
| `history.request.result` | `data.points[].performance` | `telemetry:performance` |

### 浏览器通道

| 类型 | 方向 | 类别 | replyTo | 可能的回复 | ackFirst | 可靠 | 所需能力 | 说明 | schema |
|---|---|---|---|---|---|---|---|---|---|
| `subscribe` | up | control | forbidden | — |  |  | — | 订阅流（键为流名、值为订阅参数；有序流带 after 游标）；可再次发送以增减流。 | [schema](schemas/browser/subscribe.schema.json) |
| `unsubscribe` | up | control | forbidden | — |  |  | — | 退订流（例如关掉「实时日志」开关时退订 logs）。 | [schema](schemas/browser/unsubscribe.schema.json) |
| `ready` | down | control | forbidden | — |  |  | — | 订阅确认：已订阅的流与各有序流从哪个 seq 续上。 | [schema](schemas/browser/ready.schema.json) |
| `resync` | down | control | forbidden | — |  |  | — | 这些流补不上了：前端走 REST 拉快照后再 subscribe。 | [schema](schemas/browser/resync.schema.json) |
| `watch` | up | control | forbidden | — |  |  | — | 本连接想要的上传档位（默认 live）：15 分钟没有操作时改为 minute，有操作时改回 live；不是续期（见 on-demand-panel）。 | [schema](schemas/browser/watch.schema.json) |
| `command.complete` | up | control | forbidden | — |  |  | — | 问命令补全；requestId 由页面自己编，回答里原样带回。能力 commands:complete 被接受时才能发（见 command-complete）。 | [schema](schemas/browser/command.complete.schema.json) |
| `watch_state` | down | control | forbidden | — |  |  | — | 数据现在的来源：服务器离线、插件过旧需要升级、正在取历史、每分钟或实时（见 on-demand-watch-state）。 | [schema](schemas/browser/watch_state.schema.json) |
| `log` | down | log | forbidden | — |  |  | — | 一批日志行；seq 等于本帧最后一行的 seq，可直接当 after 游标。 | [schema](schemas/browser/log.schema.json) |
| `logs_skipped` | down | log | forbidden | — |  |  | — | 背压丢行：前端显示「已跳过 N 行」，用 …/logs?after=fromSeq-1 补拉。 | [schema](schemas/browser/logs_skipped.schema.json) |
| `player_event` | down | event | forbidden | — |  |  | — | 玩家进出（FE §B 里叫 type 的字段改名 event，因为平铺帧的 type 已是消息类型）。 | [schema](schemas/browser/player_event.schema.json) |
| `presence` | down | telemetry | forbidden | — |  |  | — | 在线状态：三个字段 online、lastSeenAt、powerActionsEnabled 都必填，从未连上时为 { online: false, lastSeenAt: null, powerActionsEnabled: null }；powerActionsEnabled 取最近一次 hello.settings 或 settings.changed，离线时保留最后已知值，不为 true 时前端把电源按钮显示为灰色（用户决定第 24 条）；cloudState 见 CloudState（用户决定第 30、31 条）。订阅 status 流时立即推一帧，welcome 之后、settings.changed 之后、判离线时各推一次。 | [schema](schemas/browser/presence.schema.json) |
| `status` | down | telemetry | forbidden | — |  |  | — | 最新的服务器状态。 | [schema](schemas/browser/status.schema.json) |
| `metrics` | down | telemetry | forbidden | — |  |  | — | 给指标曲线追加一个点（由网关从 status 推出）。 | [schema](schemas/browser/metrics.schema.json) |
| `players` | down | telemetry | forbidden | — |  |  | — | 最新的在线玩家列表。 | [schema](schemas/browser/players.schema.json) |
| `error_report` | down | event | forbidden | — |  |  | — | 错误组有更新（不带堆栈）；前端据此刷新错误角标与列表。 | [schema](schemas/browser/error_report.schema.json) |
| `command_status` | down | result | forbidden | — |  |  | — | 命令状态变化（排队、已送达、已确认、完成、过期、撤销），只前进不后退；曾经发出过而没有得到确认的命令结束时带 error（见 command-unconfirmed-error）。 | [schema](schemas/browser/command_status.schema.json) |
| `command_result` | down | result | forbidden | — |  |  | — | 命令的输出；失败时 error 是原因（插件给的，或网关判的），与 command_status、CommandEntry 相同；formatted 是带格式的同一份输出，与 output 逐行对应，没有就不出现。 | [schema](schemas/browser/command_result.schema.json) |
| `command_completions` | down | result | forbidden | — |  |  | — | 命令补全的回答，只发给提问的那个连接，不要求它订阅 commands；超时、离线、限流或开关关闭时没有这一帧。 | [schema](schemas/browser/command_completions.schema.json) |
| `op_result` | down | result | forbidden | — |  |  | — | 异步操作的结果（按 kind 区分结果形状）；进度另由 op.progress 帧推送。 | [schema](schemas/browser/op_result.schema.json) |
| `op.progress` | down | result | forbidden | — |  |  | — | 同一 opId 在最终 op_result 之前可推多次进度（例如读取配置时「已读 3/9」）；网关由插件的 op.progress 转出。 | [schema](schemas/browser/op.progress.schema.json) |
| `backup_progress` | down | result | forbidden | — |  |  | — | 备份进度与完成、失败。 | [schema](schemas/browser/backup_progress.schema.json) |

## 5. 结果形状 OpOutcome

所有结果类消息的 payload 是同一个按 `status` 区分的联合：`{ status: "ok", data, message? }`、`{ status: "partial", data, code?, message?, details? }`（只有声明了 partial 的类型）、`{ status: "error", code, message, details? }`（`code` 取该类型允许的码或 `internal_error`，不带 `data`）。

| OpOutcome.status | FE OpResult.state |
|---|---|
| `ok` | `succeeded` |
| `partial` | `partial` |
| `error` | `failed` |
| 网关在截止时间内等不到回复 | `timeout` |

## 6. 错误码

| 码 | 含义 | FE 码 | 允许的插件通道类型 | 面板在哪里看到（2.4.0 起的新码） |
|---|---|---|---|---|
| `invalid_message` | 帧不是合法的 JSON、信封或 payload 不符合 schema；文件块的编号、长度或编码不对，计划任务不合 RUNTIME_CHECKS schedule-task | — | `error`, `files.download.chunk.result`, `files.upload.chunk.result`, `schedule.save.result` |  |
| `unsupported_type` | 信封头部完好，但 type 未注册 | — | `error` |  |
| `capability_not_accepted` | 该类型所需的能力没有在握手时被接受（details.capability） | — | `error` |  |
| `rate_limited` | 超出速率限制 | `rate_limited` | `error`, `player.link.created`, `history.request.result`, `files.download.open.result`, `files.upload.open.result` |  |
| `payload_too_large` | 帧或回复超过 maxFrameBytes | — | `error` |  |
| `internal_error` | 未预期的错误 | `internal_error` | `error`, `command.result`, `server.power.result`, `snapshot.request.result`, `files.list.result`, `files.read.result`, `files.write.result`, `files.delete.result`, `files.create.result`, `files.move.result`, `files.copy.result`, `config.tree.result`, `config.entries.result`, `config.update.result`, `properties.get.result`, `properties.update.result`, `backups.list.result`, `backups.create.result`, `backups.restore.result`, `backups.delete.result`, `player.action.result`, `module.response`, `player.link.created`, `player.link.completed.result`, `upm.pending.list.result`, `upm.pending.revoke.result`, `history.request.result`, `command.complete.result`, `server.info.result`, `server.scan.result`, `players.search.result`, `players.get.result`, `bans.list.result`, `bans.add.result`, `bans.remove.result`, `world.settings.get.result`, `world.settings.update.result`, `world.save.result`, `files.download.open.result`, `files.download.chunk.result`, `files.upload.open.result`, `files.upload.chunk.result`, `files.upload.commit.result`, `files.transfer.abort.result`, `schedule.list.result`, `schedule.save.result`, `schedule.delete.result`, `schedule.run.result` |  |
| `disabled_by_config` | 服主在框架配置里关掉了这项功能；details.setting 必填，是要改的配置项全名 | — | `files.create.result`, `files.move.result`, `files.copy.result`, `command.complete.result`, `server.info.result`, `server.scan.result`, `players.search.result`, `players.get.result`, `bans.list.result`, `bans.add.result`, `bans.remove.result`, `world.settings.get.result`, `world.settings.update.result`, `world.save.result`, `files.download.open.result`, `files.download.chunk.result`, `files.upload.open.result`, `files.upload.chunk.result`, `files.upload.commit.result`, `schedule.list.result`, `schedule.save.result`, `schedule.delete.result`, `schedule.run.result` | 等待式读接口：接口响应 409，details.setting；异步操作：只在 op_result.error，提交时仍是 202 |
| `invalid_cursor` | 翻页游标认不出或已失效，从第一页重读 | — | `players.search.result`, `bans.list.result` | 不直接出现：等待式读接口回 422 validation_failed，details.fields 里有 cursor |
| `command_blocked` | 命令命中封锁表（details.matched） | — | `command.result`, `schedule.save.result` |  |
| `command_failed` | 命令执行失败（dispatchCommand 返回 false 或抛异常） | — | `command.result` |  |
| `power_disabled` | 框架配置里没有打开电源动作（用户决定第 24 条） | — | `server.power.result` |  |
| `power_unsupported` | 服务器做不了这个电源动作（例如没配置重启脚本时的 restart） | — | `server.power.result` |  |
| `path_not_allowed` | 路径不在可编辑根目录内或命中禁止名单 | — | `files.list.result`, `files.read.result`, `files.write.result`, `files.delete.result`, `files.create.result`, `files.move.result`, `files.copy.result`, `config.entries.result`, `config.update.result`, `files.download.open.result`, `files.upload.open.result`, `files.upload.commit.result` |  |
| `not_found` | 文件、目录或配置不存在 | `not_found` | `files.list.result`, `files.read.result`, `files.write.result`, `files.delete.result`, `files.create.result`, `files.move.result`, `files.copy.result`, `config.entries.result`, `config.update.result`, `properties.get.result`, `properties.update.result`, `files.download.open.result`, `files.upload.open.result`, `files.upload.commit.result` |  |
| `is_directory` | 目标是目录，不是文件 | — | `files.read.result`, `files.write.result`, `files.delete.result`, `files.move.result`, `files.copy.result`, `files.download.open.result` |  |
| `not_a_directory` | 目标是文件，不是目录 | — | `files.list.result`, `files.create.result`, `files.move.result`, `files.copy.result`, `files.upload.open.result`, `files.upload.commit.result` |  |
| `file_not_editable` | 文件过大、不是合法 UTF-8 或含控制字符（RUNTIME_CHECKS file-content） | `file_not_editable` | `files.read.result`, `files.write.result`, `properties.get.result` |  |
| `file_changed` | baseVersion 与当前内容的 SHA-256 不符（文件、配置、服务器属性共用） | `file_changed` | `files.write.result`, `config.update.result`, `properties.update.result` |  |
| `write_denied` | 服务器没有写入权限 | `write_denied` | `files.write.result`, `files.delete.result`, `files.create.result`, `files.move.result`, `files.copy.result`, `config.update.result`, `properties.update.result`, `backups.create.result`, `backups.delete.result`, `upm.pending.revoke.result`, `files.upload.open.result`, `files.upload.chunk.result`, `files.upload.commit.result`, `schedule.save.result`, `schedule.delete.result` |  |
| `config_invalid` | 配置文件解析失败（YAML） | — | `config.entries.result`, `config.update.result` |  |
| `already_exists` | 目标已存在，什么都没改 | — | `files.create.result`, `files.move.result`, `files.copy.result`, `files.upload.open.result`, `files.upload.commit.result` | 开始上传：接口响应 409；其余只在 op_result.error |
| `file_too_large` | 文件大于上传下载的单文件上限；details.maxBytes 必填，是上限的字节数 | — | `files.download.open.result` | 接口响应 409，details.maxBytes |
| `transfer_not_found` | 这次上传或下载不存在：已结束、已放弃、太久没有动静，或中途断过线 | — | `files.download.chunk.result`, `files.upload.chunk.result`, `files.upload.commit.result` | 传块：接口响应 404；提交：只在 op_result.error |
| `checksum_mismatch` | 上传的内容没收齐，或长度、SHA-256 与开始时说的不符；文件没有出现 | — | `files.upload.commit.result` | 只在 op_result.error |
| `backup_not_found` | 备份不存在 | — | `backups.restore.result`, `backups.delete.result` |  |
| `backup_not_restorable` | 备份没有完成或已失败，不能回档 | `backup_not_restorable` | `backups.restore.result` |  |
| `backup_in_progress` | 已有备份或回档在进行 | — | `backups.create.result`, `backups.restore.result`, `backups.delete.result` |  |
| `pending_not_found` | 该待生效项不存在（已被撤销、已被替换或已生效） | — | `upm.pending.revoke.result` |  |
| `pending_changed` | 修订号不符：该项在读取之后被改过 | — | `upm.pending.revoke.result` |  |
| `pending_not_revocable` | 该项的状态不允许撤销（上次启动失败、需要服主手动处理，或启动尚未补完） | — | `upm.pending.revoke.result` |  |
| `player_not_online` | 被操作的玩家或传送目标玩家不在线 | — | `player.action.result` |  |
| `world_not_found` | 世界不存在（传送到坐标、读写世界设置、保存世界） | — | `player.action.result`, `world.settings.get.result`, `world.settings.update.result`, `world.save.result` | 读世界设置：接口响应 404；其余只在 op_result.error |
| `player_not_found` | 名册里没有这个 UUID | — | `players.get.result` | 接口响应 404 |
| `already_banned` | 该玩家已被封禁，原来的封禁没有改动 | — | `bans.add.result` | 只在 op_result.error |
| `not_banned` | 该玩家没有被封禁 | — | `bans.remove.result` | 只在 op_result.error |
| `schedule_changed` | 修订号不符：计划任务在读取之后被改过，这次什么都没改 | — | `schedule.save.result`, `schedule.delete.result` | 只在 op_result.error |
| `schedule_not_found` | 没有这个编号的计划任务 | — | `schedule.save.result`, `schedule.delete.result`, `schedule.run.result` | 只在 op_result.error |
| `schedule_limit` | 计划任务已有 50 个，不能再新建 | — | `schedule.save.result` | 只在 op_result.error |
| `link_not_permitted` | 这台服务器或这位玩家不允许生成链接 | `link_not_permitted` | `player.link.created` |  |
| `module_not_found` | 没有模块响应这个请求 | — | `module.response` |  |
| `module_error` | 模块响应者抛出异常 | — | `module.response` |  |
| `deadline_exceeded` | 模块响应者超时 | — | `module.response` |  |
| `account_exists` | 该玩家已有游戏账号 | — | `player.link.completed.result` |  |
| `auth_plugin_unavailable` | 服务器没有可用的游戏内登录插件 | — | `player.link.completed.result` |  |
| `registration_rejected` | 服务器规则拒绝建号 | `registration_rejected` | `player.link.completed.result` |  |
| `timeout` | 网关在截止时间内没等到服务器的回复 | — | 网关专用：只出现在 `op_result`、`command_status` 与 `CommandEntry` 的 `error.code` |  |
| `server_offline` | 服务器离线，请求没有发出。例外：等待式接口在等待中断线，仍回 409 server_offline，此时可能已经执行 | `server_offline` | 网关专用：只出现在 `op_result`、`command_status` 与 `CommandEntry` 的 `error.code` |  |
| `delivery_unconfirmed` | 连接在服务器确认前断开，可能没有执行，也可能已经执行 | — | 网关专用：只出现在 `op_result`、`command_status` 与 `CommandEntry` 的 `error.code` | 只由网关产生：op_result、command_status、command_result 与 CommandEntry 的 error |

## 7. 关闭码与客户端动作

### 插件 WebSocket（网关 → 插件）

| 关闭码 | 名称 | 动作 | 插件做什么 |
|---|---|---|---|
| 1000 | `normal` | `backoff` | 按 BACKOFF 指数退避（1 秒起、上限 60 秒、全抖动）后重连。 |
| 1001 | `goingAway` | `backoff` | 网关重启或部署。按 BACKOFF 指数退避（1 秒起、上限 60 秒、全抖动）后重连。 |
| 1009 | `messageTooBig` | `backoff` | 帧超过平台上限。按 BACKOFF 指数退避（1 秒起、上限 60 秒、全抖动）后重连。 |
| 1011 | `internalError` | `backoff` | 按 BACKOFF 指数退避（1 秒起、上限 60 秒、全抖动）后重连。 |
| 4000 | `superseded` | `superseded` | 同一凭据的新连接顶替了本连接。按 BACKOFF_LONG 等待并在控制台警告「另一处正在使用同一凭据」；连续 SUPERSEDED_RULE.maxConsecutive 次被顶替（中间没有持续 stableConnectionMs 以上的连接）就停止重连并打印 consoleMessage。网关一方始终保留最新连接。 |
| 4400 | `invalidHello` | `backoff_long` | hello 非法，或 welcome 之前发了别的帧。按 BACKOFF_LONG 长退避（60 秒起、上限 15 分钟、全抖动）后重连；这通常是插件自身的问题，快速重连只会重复失败。 |
| 4401 | `credentialRevoked` | `terminate_delete_credential` | 凭据被吊销（服主撤销或删除服务器）。终止重连状态机、删除本地凭据，控制台提示「凭据已失效，请执行 /ulticloud login」。 |
| 4402 | `planLimit` | `plan_limited_retry` | 服务器因账号套餐超限被停用（不是凭据问题）。保留凭据，停止短间隔重连，改为每 PLAN_LIMIT_RULE.retryIntervalMs（15 分钟）静默重试一次；控制台给出原因与 402 响应体里的 manageUrl，/ulticloud reconnect 立即重试。 |
| 4408 | `helloTimeout` | `backoff` | 连接后 helloTimeoutMs 内没收到 hello。按 BACKOFF 指数退避（1 秒起、上限 60 秒、全抖动）后重连。 |
| 4426 | `protocolUnsupported` | `terminate_prompt_upgrade` | hello.protocol 与升级头不一致（防御）。终止重连、保留凭据，控制台提示升级 UltiTools（426 时带 X-UltiCloud-Min-Framework 给出的最低版本）。 |
| 4429 | `abusiveRate` | `backoff_long` | 滥用速率（含 60 秒内超过 20 个非法帧）。按 BACKOFF_LONG 长退避（60 秒起、上限 15 分钟、全抖动）后重连；这通常是插件自身的问题，快速重连只会重复失败。 |

未列出的关闭码 → `backoff`。

### 插件握手（升级请求）的 HTTP 状态

| 状态 | 错误码 | 动作 | 插件做什么 |
|---|---|---|---|
| 401 | `invalid_credential` | `terminate_delete_credential` | 终止重连状态机、删除本地凭据，控制台提示「凭据已失效，请执行 /ulticloud login」。 |
| 402 | `plan_limit` | `plan_limited_retry` | 保留凭据，停止短间隔重连，改为每 PLAN_LIMIT_RULE.retryIntervalMs（15 分钟）静默重试一次；控制台给出原因与 402 响应体里的 manageUrl，/ulticloud reconnect 立即重试。 |
| 426 | `upgrade_required` | `terminate_prompt_upgrade` | 终止重连、保留凭据，控制台提示升级 UltiTools（426 时带 X-UltiCloud-Min-Framework 给出的最低版本）。 |
| 429 | `rate_limited` | `backoff_long` | 按 BACKOFF_LONG 长退避（60 秒起、上限 15 分钟、全抖动）后重连；这通常是插件自身的问题，快速重连只会重复失败。有 Retry-After 时取两者中较大的等待时间。 |

其余 4xx → `backoff_long`；5xx 与网络错误 → `backoff`。

### 浏览器 WebSocket（DO → 浏览器）

| 关闭码 | 名称 | 动作 | 前端做什么 |
|---|---|---|---|
| 4401 | `sessionInvalid` | `redirect_login` | 面板会话失效：跳转登录页（带 redirect）。 |
| 4403 | `forbidden` | `show_forbidden` | 无权访问这台服务器：显示 403。 |
| 4409 | `resyncRequired` | `resync_then_reconnect` | 需要重新同步：走 REST 拉快照，再带新游标重连。 |

其余关闭码（1000、1001、1006、1011 等）→ 退避后带各流 `after` 游标重连。

### 退避参数与规则

| 名称 | 值 |
|---|---|
| BACKOFF | `{"initialMs":1000,"maxMs":60000,"jitter":"full"}` |
| BACKOFF_LONG | `{"initialMs":60000,"maxMs":900000,"jitter":"full"}` |
| BROWSER_BACKOFF | `{"initialMs":1000,"maxMs":30000,"jitter":"full"}` |
| SUPERSEDED_RULE（4000 被顶替） | `{"backoff":"backoff_long","maxConsecutive":3,"stableConnectionMs":600000,"consoleMessage":"另一处正在使用同一个 UltiCloud 凭据；本服务器已停止重连。确认后在要接入的服务器上执行 /ulticloud login。"}` |
| PLAN_LIMIT_RULE（4402 / 402 套餐超限） | `{"retryIntervalMs":900000,"keepCredential":true,"reconnectCommand":"/ulticloud reconnect","consoleMessage":"本服务器因账号套餐超限已暂停云连接（凭据保留）。续费或在面板里把它选为保留后会自动恢复；也可执行 /ulticloud reconnect 立即重试。"}` |

## 8. 限额

`welcome.limits` 的默认值（`DEFAULT_LIMITS`）：

| 字段 | 默认值 |
|---|---|
| `maxFrameBytes` | 1048576 |
| `log.ratePerSec` | 50 |
| `log.burst` | 200 |
| `log.lineMaxBytes` | 8192 |
| `log.batchMaxLines` | 100 |
| `outboxMax` | 1000 |
| `commandDedupeMax` | 1000 |
| `commandDedupeTtlSeconds` | 86400 |
| `commandOutputMaxBytes` | 65536 |
| `fileMaxBytes` | 393216 |

schema 硬上限（`SCHEMA_CAPS`，单位是字符或条数；字符数不会超过 UTF-8 字节数，所以它是字节限额的可靠必要条件）。信封开销上限 `ENVELOPE_OVERHEAD_MAX_BYTES` = 4096。

| 名称 | 值 |
|---|---|
| `logMessageMaxChars` | 8192 |
| `logBatchMaxItems` | 100 |
| `commandOutputMaxItems` | 1000 |
| `commandOutputLineMaxChars` | 4096 |
| `fileContentMaxChars` | 393216 |
| `stackTraceMaxChars` | 16384 |
| `listMaxItems` | 2000 |
| `playersMaxItems` | 1000 |
| `pluginsMaxItems` | 1000 |
| `worldsMaxItems` | 200 |
| `backupsMaxItems` | 500 |
| `pendingMaxItems` | 200 |
| `pendingFilesMaxItems` | 16 |
| `pendingWarningsMaxItems` | 4 |
| `pendingContentKindsMaxItems` | 16 |
| `configEntriesMaxItems` | 2000 |
| `historyMaxItems` | 500 |
| `historyMetricsMaxItems` | 5040 |
| `capabilitiesMaxItems` | 64 |
| `ackIdsMaxItems` | 500 |
| `completionsMaxItems` | 100 |
| `formattedSegmentsMaxItems` | 200 |
| `pluginDependenciesMaxItems` | 50 |
| `notLoadedPluginsMaxItems` | 200 |
| `scanTypesMaxItems` | 200 |
| `scanChunksMaxItems` | 25 |
| `directoryPageMaxItems` | 50 |
| `worldRulesMaxItems` | 300 |
| `worldManagedMaxItems` | 50 |
| `worldChangesMaxItems` | 100 |
| `fileChunkMaxChars` | 349528 |
| `scheduleTasksMaxItems` | 50 |
| `scheduleActionsMaxItems` | 10 |

**字节规则不在 schema 里，由下面的运行时检查保证**（`RUNTIME_CHECKS`）：

| id | 规则 | 怎么量 | 谁检查 | 违反时 |
|---|---|---|---|---|
| `frame-bytes` | 单帧原始 UTF-8 字节数 ≤ maxFrameBytes | 收到的文本帧的 UTF-8 字节数（JSON.parse 之前） | both | 框架发送前分批保证；网关在 JSON.parse 之前检查，超出回 error { code: payload_too_large } 并丢弃该帧 |
| `log-line-bytes` | 单行日志序列化后 ≤ log.lineMaxBytes | JSON.stringify(line) 的 UTF-8 字节数 | both | 框架截断 message（末尾加 …[truncated]）；网关发现超出即按 frame-bytes 处理整帧 |
| `log-batch-lines` | 每批日志行数 ≤ log.batchMaxLines | log.lines.lines 的元素个数（schema 另查硬上限 100） | both | 框架分批发送；网关拒收整帧（invalid_message） |
| `command-output-bytes` | 命令输出序列化后 ≤ commandOutputMaxBytes；带 formatted 时两份合计 | JSON.stringify(output) 的 UTF-8 字节数，带 formatted 时加上 JSON.stringify(formatted) 的 | framework | 有 formatted 就先整份去掉它；output 自己仍超出时，框架截断输出并置 truncated: true |
| `plugins-frame-bytes` | plugins.snapshot 整帧 ≤ maxFrameBytes | 整帧的 UTF-8 字节数 | framework | 框架先去掉全部 details、保留 notLoaded；仍超出再整个去掉 notLoaded |
| `error-details-keys` | 发给面板的 error.details（op_result 与命令）最多 16 个键 | details 自身的键数；插件上行的 details 不受此限，已发布的插件可能带得更多 | gateway | 网关只保留前 16 个键，其余丢掉，不拒收插件的回答 |
| `file-content` | 文件原始字节 ≤ fileMaxBytes，必须是合法 UTF-8，且不含 TAB/LF/CR 以外的 C0 控制字符与 DEL | 磁盘上文件的原始字节；files.write 的 content 按 UTF-8 编码后的字节 | both | 框架回 file_not_editable；files.write 由网关在下发前按同一规则检查 |
| `file-chunk` | 文件块解码后，除最后一块外正好 fileTransfer.chunkBytes 字节，最后一块是余下的字节数；data 是标准 base64，长度是 4 的倍数，用 = 补齐，不换行 | data 解码后的字节数，对照打开时的 sizeBytes 与 index；正反用例见 fixtures/file-chunk-check.json | both | 框架回 invalid_message，这一块不算，传输还在；浏览器一侧的请求体超过 fileTransfer.chunkBytes 时，接口先回 413 payload_too_large。插件发来的下载块解不开，或超过 fileTransfer.chunkBytes 时，接口回 502 server_operation_failed，details.reason 是 invalid_message；接口不知道文件总长，块短了由浏览器核对 SHA-256 发现 |
| `schedule-task` | 一个计划任务里，全部 command 与 text 合计不超过 SCHEDULE_TEXT_MAX_CHARS（4096）字；restart 最多一个，而且只能是最后一个动作；name、command、text 里没有不成对的代理字符（从中间截断一个表情会剩下半个） | 字符串长度之和（UTF-16 码元，和 Java 的 String.length() 相同）；正反用例见 fixtures/schedule-task-check.json | both | 接口在下发前回 422 validation_failed；框架回 invalid_message，不保存 |
| `log-rate` | 每服务器日志令牌桶：log.ratePerSec 每秒、突发 log.burst | 网关按行计数 | gateway | 网关超出即丢，并向浏览器发 logs_skipped；最多每分钟向插件发一次 error { code: rate_limited } |
| `telemetry-coalesce` | 遥测只保留每种快照的最新值 | status、players.snapshot、plugins.snapshot、worlds.snapshot 各一份 | gateway | 网关合并，不排队；新值覆盖旧值 |

## 9. 时序与语义

心跳不是消息：插件与浏览器都发**文本帧** `ping`，DO 用 WebSocket auto-response 回文本帧 `pong`（不唤醒 DO），不入信封。

| 常量 | 值 |
|---|---|
| `version` | 2 |
| `timing.helloTimeoutMs` | 10000 |
| `timing.requestDeadlineMs` | 30000 |
| `timing.readDeadlineMs` | 10000 |
| `timing.completionDeadlineMs` | 3000 |
| `timing.scanLimitMs` | 20000 |
| `timing.heartbeatIntervalMs` | 30000 |
| `timing.heartbeatTimeoutMs` | 90000 |
| `timing.gatewayIdleTimeoutMs` | 120000 |
| `timing.statusIntervalMs` | 10000 |
| `timing.playersSnapshotMinIntervalMs` | 10000 |
| `timing.snapshotCoalesceMs` | 10000 |
| `timing.logFlushIntervalMs` | 1000 |
| `timing.outboxFlushIntervalMs` | 30000 |
| `eventDedupeTtlSeconds` | 86400 |
| `fileTransfer.maxFileBytes` | 10485760 |
| `fileTransfer.chunkBytes` | 262144 |
| `fileTransfer.maxConcurrent` | 2 |
| `fileTransfer.idleMs` | 60000 |
| `queuedCommandTtlSeconds` | 600 |
| `playerLinkTtlSeconds` | 600 |
| `heartbeat.ping` | ping |
| `heartbeat.pong` | pong |
| `ack.flushMs` | 1000 |
| `ack.batchMax` | 100 |
| `invalidFrames.max` | 20 |
| `invalidFrames.windowMs` | 60000 |
| `rateLimitedNoticeMinIntervalMs` | 60000 |
| `browser.pingIntervalMs` | 30000 |
| `browser.idleReconnectMs` | 75000 |
| `onDemand.minuteMs` | 60000 |
| `onDemand.hourMs` | 3600000 |
| `onDemand.watch.ttlSeconds` | 180 |
| `onDemand.watch.renewAfterMs` | 60000 |
| `onDemand.watch.minuteLogLines` | 100 |
| `onDemand.keep.logLines` | 5000 |
| `onDemand.keep.metricsMs` | 604800000 |
| `onDemand.keep.playerEventsMs` | 604800000 |
| `onDemand.keep.playerEvents` | 20000 |
| `onDemand.history.queueMax` | 8 |
| `onDemand.hourly.sendDelayMinMs` | 60000 |
| `onDemand.hourly.sendDelayMaxMs` | 600000 |
| `onDemand.hourly.keepHours` | 168 |
| `onDemand.listStatus.cacheMs` | 60000 |
| `onDemand.listStatus.waitMs` | 2000 |
| `onDemand.snapshotRead.cacheMs` | 60000 |
| `onDemand.snapshotRead.waitMs` | 5000 |
| `onDemand.panel.hiddenStopMs` | 60000 |
| `onDemand.panel.idleToMinuteMs` | 900000 |
| `onDemand.panel.staleMs` | 90000 |

- **①heartbeat** 心跳：插件每 heartbeatIntervalMs 发文本帧 ping，heartbeatTimeoutMs 内没收到 pong 即关闭并按退避重连；网关 gatewayIdleTimeoutMs 内没收到任何帧判离线，但不主动断开连接（连接由插件的 pong 超时来关）。不要依赖 WebSocket 协议层的 ping 控制帧。
- **②ack-first** 执行前确认类请求（ackFirst：command.execute、server.power、backups.restore）：收到即回 command.ack，先把信封 id 落盘进去重集合再执行；重复 id 只重回 command.ack，不重新执行、不要求缓存结果；网关在截止时间内没拿到结果，状态停在 acked。
- **command-redelivery** 已发送未确认（delivered：网关已经发出，还没收到 command.ack）的请求按种类处理，2.4.0 起取代「24 小时内每次重连都重发」。控制台命令：从创建时刻起 queuedCommandTtlSeconds 内，插件重连后网关用同一信封 id 重发；超过仍未确认就标 expired。电源动作与回档：承载它的连接结束（包括判离线、被新连接顶替）时还没确认，网关立即标 failed，绝不重发；连接一直没断、插件却不确认时，从创建时刻起 queuedCommandTtlSeconds 仍未确认，同样标 failed，不重发。插件按信封 id 去重的规则与 commandDedupeTtlSeconds 不变。
- **command-cancel** 可以撤销的是 queued 的控制台命令，以及服务器离线时 delivered 的控制台命令；撤销后者只表示网关不再重发，不保证服务器没有执行。命令状态只前进不后退：delivered 不会改回 queued，已经结束的命令不再改变。
- **command-unconfirmed-error** 命令的 error 与 op_result 的 error 同形。插件回了错误时，error 取插件的 code 与 message。曾经发出过、没有得到确认的命令，不管以 failed、expired 还是 cancelled 结束，都带 error { code: delivery_unconfirmed }：可能没有执行，也可能已经执行。从没发出过的命令，过期和撤销都不带错误；网关自己判为 failed 的（例如补发时超过单帧上限），error 是网关给的原因。凡以 failed 结束的命令，不管是插件回的错误还是网关判的，command_status、command_result 与 CommandEntry 三处带同一个 error；expired 与 cancelled 没有 command_result 帧，只在另外两处带。没有错误时 error 省略或为 null，含义相同。CommandEntry.expiresAt 与 command_status.expiresAt：queued 与 delivered 的控制台命令都是创建时刻 + queuedCommandTtlSeconds，表示最晚到这个时刻仍可能执行；电源动作与回档从不重发，没有这个时刻。
- **③at-most-once** 其余请求至多一次：断线或超过 requestDeadlineMs 即结束，网关不排队、不重投。超过期限按 timeout；发出之后、等待结果时断线，异步操作的 op_result.error 是 delivery_unconfirmed，等待式接口（一直等到服务器回答才响应）回 409 server_offline。
- **④snapshot-request** snapshot.request：插件先推所请求的快照（status、plugins.snapshot、worlds.snapshot），再回 snapshot.request.result。
- **⑤power** server.power：插件先回 command.ack，再回 server.power.result，然后才开始关服或重启；电源动作不经命令封锁表，框架配置里没打开时回 power_disabled。
- **⑥telemetry-cadence** 遥测节奏：status 每 statusIntervalMs 一次；players.snapshot 变化时最多每 playersSnapshotMinIntervalMs 一次；plugins.snapshot、worlds.snapshot 在 welcome 后各一次、变化时（合并 snapshotCoalesceMs）与被请求时再发；日志每 logFlushIntervalMs 冲刷一次或满批即发。接受了 on-demand 的连接改按 on-demand-cadence。
- **⑦reliable-events** 可靠事件（player.join、player.leave）：进插件 outbox（内存 + 每 outboxFlushIntervalMs 有改动时落盘、关服时落盘），网关批量回 ack { ids }，插件收到才删除；outbox 满时丢最旧的并在下次 welcome 后发 outbox.overflow；网关按 id 去重，保留 eventDedupeTtlSeconds。崩溃丢最后 30 秒属已知限制。接受了 on-demand 的连接上，这两种事件不进 outbox、不等 ack（见 on-demand-seq），升级前遗留在 outbox 里的直接丢弃；stats.hourly 见 on-demand-hourly。
- **⑧capabilities** 网关只发对方 accepted 里有能力的类型，插件只发自己声明且被接受的能力的类型；回复类型继承请求的能力；module.request 只发给声明了 `modules:<module>@<版本>` 的插件。
- **⑨cross-element** 数组元素唯一、done ≤ total 等跨元素约束不在 schema 里（JSON Schema 与 zod 无法一致表达），由接收方容忍：去重或忽略。
- **⑩hello-first** 连接建立后插件的第一帧必须是 hello，welcome 之前发出的其它帧一律被丢弃并以 4400 关闭（outbox 在 welcome 之后重发，不会丢）；welcome 每条连接只发一次，限额只在重连时变化。
- **⑪ack-cadence** 网关收到可靠事件后最迟 ack.flushMs 或攒满 ack.batchMax 个就回一次 ack（schema 上限每个 ack 500 个 id）。
- **⑫invalid-frames** 非法帧回 error { code: invalid_message, replyTo? } 并丢弃该帧，连接保持；invalidFrames.windowMs 内超过 invalidFrames.max 个非法帧以 4429 关闭。
- **⑬oversized-reply** 一条回复本身超过 maxFrameBytes（回复无法分批）时，插件改回 error { code: payload_too_large, replyTo }；网关下发请求前同样检查帧大小。
- **⑭log-rate-notice** 网关的日志令牌桶超出时最多每 rateLimitedNoticeMinIntervalMs 向插件发一次 error { code: rate_limited }（无 replyTo）；插件只需在本地按 log.ratePerSec/burst 节流，不必回报。
- **⑮credential-rotate** credential.rotate（graceSeconds 默认 86400）：当前连接继续使用，插件原子写盘后回 credential.rotate.ack，网关收到 ack 即作废旧凭据（当前连接已在升级时认证，不受影响），下次连接才用新凭据；面板发起的轮换在浏览器通道以 op_result { kind: credential.rotate } 报告，requestDeadlineMs 内收到 ack 为 succeeded，否则 timeout（轮换继续）；插件没 ack 时网关在之后每次 welcome 后重发同一次轮换，直到 ack 或 graceSeconds 到期。
- **⑯server-id-mismatch** welcome.serverId 必须等于设备授权时拿到的 serverId；不等时插件以 1000 关闭、停止重连、保留凭据并在控制台报错（这只会是服务端缺陷）。
- **⑰browser-heartbeat** 浏览器每 browser.pingIntervalMs 发文本帧 ping，DO 用 auto-response 回 pong；browser.idleReconnectMs 内没收到任何帧就断开，并带各流 after 游标重连。
- **⑱string-length** 字符串上限：zod 按 UTF-16 码元计数，JSON Schema maxLength 按码点计数，二者只在「接近上限且含四字节字符」时结论不同；契约的上限都远大于实际值，这一差异只写进文档、不另设防。
- **⑲link-completed** player.link.completed 至少一次投递：网关在收到 player.link.completed.result 之前，每次 welcome 之后用同一信封 id 重投，最长 eventDedupeTtlSeconds；插件按 id 去重（与命令共用去重集合）并记下当次回执，重复时不再建号、只重发回执。player.link.expired 只是提示，至多一次投递。
- **⑳presence** 网关向订阅了 status 流的浏览器推 presence：订阅时立即推当前值，插件 welcome 之后、收到 settings.changed 之后、判离线时各推一次；从未连上的服务器推 { online: false, lastSeenAt: null, powerActionsEnabled: null }。
- **㉑outbox-overflow** outbox.overflow 的 dropped 是自上次成功发出 outbox.overflow 以来丢掉的事件数；插件在 welcome 之后发一次、发出即清零；它是控制消息，网关不 ack 它。
- **㉒upgrade-headers** 升级请求缺 X-UltiCloud-Protocol 或 X-UltiCloud-Framework 任一个头都回 426（upgrade.ts）；hello.protocol 与升级头不一致时网关以 4426 关闭。
- **㉓plan-limit** 套餐超限停用（用户决定第 30 条，protocol-v2-decisions.md i）：服务器进入「因超限停用」时，网关立即以 4402 关闭其当前连接，停用期间升级请求一律回 402 plan_limit；插件保留本地凭据，停止短间隔重连，改为每 15 分钟静默重试一次，控制台给出原因与面板链接（manageUrl），/ulticloud reconnect 立即重试；续费或服主把这台选为保留后，下一次重试即恢复。7 天宽限期内连接照常，hello/welcome 不变。4402 与「凭据已吊销」（删凭据并终止）严格区分，动作见 close-codes.ts。
- **upm-pending-list-fields** 框架在发送前把 requestedBy.name、failure、模块名和版本号截断到各自的上限；失败原因为空时，框架用非空的占位文字替代。任何一个字段超限都会让整帧无效，所以截断是框架的义务。框架只上报匹配 PendingFileName 模式的文件名；不匹配的文件名不放进清单，不得让整帧失效。
- **upm-pending-revoke** upm.pending.revoke：revision 不等于当前值回 pending_changed；该 id 没有项回 pending_not_found；needs_operator / in_progress / failed 不可撤销，回 pending_not_revocable；删除记录写盘失败回 write_denied。pending / downloading 可撤销；撤销成功返回撤销前的那一项。正在下载的变更没有修订号（revision 为 null）：同一模块正在下载时，插件对它的第二次安装或更新回忙，不会同时有两次下载；每次下载的 id 也不同（UltiTools 7.7.2 起），所以拿旧清单去撤销只会得到 pending_not_found，不会撤到后来的那次。
- **㉔player-link** 玩家链接（protocol-v2-decisions.md j）：链接有效期固定 10 分钟（playerLinkTtlSeconds = 600，expiresAt = 签发时刻 + 600s），一次性使用；同一玩家再次 /panel 会使旧链接 cancelled。link_not_permitted（player.link.created 的失败码，后端判定）：服务器处于停用状态（suspended_plan_limit / needs_reconnect）、服主关闭了玩家链接，或该游戏身份被后端封禁 → 不签发链接。player.link.expired.reason = denied：网页上的用户在确认页明确点了「不是我 / 拒绝」；cancelled：插件或玩家主动取消（下线、重新 /panel 覆盖旧链接）；expired：到期未完成。player.link.completed.result 的 registration_rejected：服务器自身规则拒绝建号（如 UltiLogin 同 IP 注册上限、名字被封禁、注册关闭）；auth_plugin_unavailable 只用于「没有可用的登录插件」；面板对 registration_rejected 显示「这台服务器的规则不允许为你建游戏账号，请联系服主」。
- **backups-one-restore** 插件声明 backups 能力的前提：一次回档还在进行时（从接受请求到服务器重启后回档结束，中途断线重连也算），对信封 id 不同的第二个 backups.restore，照常先回 command.ack，再回 backups.restore.result { status: error, code: backup_in_progress }，不执行也不排队。网关也会拦，但短暂断线后它分不清上一次回档是否还在跑，会放行新的请求，所以最后一道由插件负责。
- **backups-real-path** 插件声明 backups 能力的前提：执行 backups.delete 与 backups.restore 之前，必须把备份编号解析成真实路径（跟随符号链接之后），确认它在备份目录内；按 / 与 \ 分段后含有 .. 这一段的编号，以及任何指向备份目录外的链接，一律拒绝（x..y 这样的编号里没有 .. 这一段，是合法的）。契约对编号的格式检查不能代替这一步。必须有测试覆盖删除和回档两条路，各含 .. 与指向目录外的链接。
- **on-demand-handshake** 按需上传（能力 on-demand）：插件在本机保存历史，只在有人观看时上传。网关只有在 hello 声明了 on-demand 时才接受 telemetry、logs、events:players；没声明就从 accepted 里去掉这三种，旧插件按 ⑧ 便不会发送，命令、配置、文件、备份、错误报告、玩家链接照常。accepted 含 on-demand 的连接上，下面各条 on-demand-* 取代 ⑥ 的节奏与 ⑦ 对 player.join、player.leave 的规定：welcome 之后插件不主动发 status、快照、日志或玩家进出，等 watch.set 或 snapshot.request。accepted 里没有 on-demand（旧网关）时，新插件必须按 ⑥⑦ 持续上传，不带 seq，也不发 stats.hourly。
- **on-demand-watch** watch.set 是声明式的，start 整份替换上一份：data 里没有的立即停发。只在当前连接有效，断线即作废，插件不落盘；重连后由网关在 welcome 之后重发。网关在以下时刻发 start：第一个浏览器订阅了 logs、events 或 status；订阅的并集或档位变了；续期；以及当前没有有效的观看、却收到了订阅者的 subscribe 或 watch 帧（并集没变也要发）。有效的观看指本条插件连接上发过 start、之后没有发 stop、且距最近一次 start 未满 ttlSeconds。data 是各浏览器订阅的并集（status → status、logs → logs、events → player_events），只列对应能力被接受的；telemetry 被接受时总是带上 status。有任一浏览器要 live 就用 live，全部是 minute 才用 minute。最后一个订阅者离开（退订或关闭）时网关立即发 stop；只订阅 commands 不算观看。snapshots：没有有效的观看时发的 start 一律为 true（所以每次 welcome 后的第一个 start 都是），有新浏览器订阅 status 时也为 true，插件立即各发一次 status、players.snapshot、plugins.snapshot、worlds.snapshot；其余的续期与改档为 false。
- **on-demand-renew** 续期由网关发，依据是浏览器原有的文本帧 ping（每 browser.pingIntervalMs 一次），面板不发专门的续期消息。网关距上次 start 满 onDemand.watch.renewAfterMs 后，只要还有订阅者在 browser.idleReconnectMs 内发过 ping 或任何帧，就再发一次 start（ttlSeconds = onDemand.watch.ttlSeconds）。两种档位下 status 至少每分钟来一帧，网关可以在收到插件帧时顺便检查，不必为续期另设定时器；只有 telemetry 没被接受时才需要。另外，有有效的观看时网关必须设一个到期闹钟（最近一次 start + ttlSeconds；闹钟响时发现期间续过，就改到新的到期时刻），发 stop、插件断线后不再需要：到点仍没续上，说明所有浏览器都停发 ping 超过了续期所需的时间（例如合上笔记本），这次观看作废，网关给每个订阅者发一次 resync，streams 是它订阅的 logs、events、status。浏览器恢复后会处理这一帧并重新 subscribe，于是重新发 start；不能靠 ping 发现它恢复，自动应答不唤醒网关。插件从收到 start 起用单调时钟计时，满 ttlSeconds 没有新的 start 就自己停，不依赖网关提醒，也不回报。
- **on-demand-cadence** live：status 每 statusIntervalMs、快照在变化时最多每 10 秒、日志每 logFlushIntervalMs 或满批、玩家进出立即。minute：每 onDemand.minuteMs 合成一次——一帧 status；有变化的快照各一帧；日志只发最近 onDemand.watch.minuteLogLines 行，前面没发的写进 skipped；期间的玩家进出全部发出，信封 ts 仍是事件发生的时刻。start 让 logs 或 player_events 从没在上传变为上传时，这一种只推此后编号的条目，之前的由历史补；续期、改档时已在上传的种类接着推，还没发出的批次照发。插件因限速或队列满而没推的日志，都在下一帧 log.lines 的 skipped 里报出（这些行仍在本机，可用历史读到），网关原样转成 logs_skipped。
- **on-demand-seq** 日志行与玩家进出由插件编号，两者各自一套；网关不再编号，把插件的 seq 原样当作浏览器通道和 REST 的 seq。规则：每次进程启动时，第一个 seq = max(本机最后保存的 seq + 1, 启动时刻的 Unix 毫秒 × 1000)，之后每条加 1，不论有没有人观看。这样重启后总是更大、不复用（包括崩溃时丢了最后几行没落盘的情况），同一次运行内的空档就表示漏了；重启造成的跳号，面板按空档补拉一次即可接上。已知限制：崩溃丢了最后几行、同时系统时钟又被往回拨时，可能复用这几行的 seq。网关时代的旧 seq 都更小，面板拿旧游标来会得到 resync。面板命令由插件写一行级别 CMD 的日志：第一次收到 command.execute 时写「> 命令」（已登记敏感命令的参数替换为 ***），commandId 是该请求的信封 id；网关不再往日志流插入自己的行。
- **on-demand-storage** 插件在本机保存 onDemand.keep 规定的日志、分钟曲线（取每分钟最后一次 status 采样）与玩家进出，重启后仍可读，写盘不在主线程。日志必须取自已脱敏的上云管线，不得读 latest.log（里面有未脱敏的命令参数）。对应开关（logs、telemetry、events:players）关掉时，不保存也不回答。
- **on-demand-history** history.request：kind 为 logs、metrics、player_events，分别还需要 logs、telemetry、events:players 被接受，插件本地开关关掉时回 error { code: capability_not_accepted }。logs 与 player_events 按 seq 翻页，与 REST 相同：只给 after 往后取；只给 before 取它之前最近的一页；都给时在两者之间从 after 往后取；都不给从最早开始。metrics 取 [from, to] 内的点，下一页的 from = 本页最后一点的 at + 60000。条目一律升序，levels 只过滤 lines；hasMore 表示同一方向还有符合条件的条目。earliestSeq（仍保存的最旧一条）、latestSeq（已编号的最大值）、counts（保存范围内各级别行数，不受过滤影响）与条目取自同一时刻，并包含已编号但还没落盘的条目。插件逐个处理请求，等待中的超过 onDemand.history.queueMax 时回 rate_limited；整帧超过 maxFrameBytes 之前就停止装入并置 hasMore: true，至少装一条；装不下时从远离游标的一端舍去：往后取的舍去最新的，只给 before 时舍去最旧的，留下紧挨 before 的那些。REST 的 nextAfter：有条目时取最后一条的 seq；空页取 latestSeq（给了 before 时取它与 before − 1 的较小值），且不小于请求的 after；REST 的 availability 不是 available 时没有条目，nextAfter 取请求的 after，没有则 0。
- **on-demand-backfill** 浏览器带 after 订阅 logs 或 events 时，网关先保证 watch.set 已发出，再用 history.request 从 after 逐页读到 hasMore 为 false，把条目只发给这个连接，期间该连接的 watch_state 为 loading_history。读完之前不向它转发这条流的实时帧，但记下期间收到的最大 seq（含 skipped 的 toSeq）；hasMore 为 false 而这一页的 latestSeq 小于记下的最大 seq 时，从已发的最后一条起再取一页，直到不小于为止。读完之后丢掉 seq 不大于已补到的 latestSeq 的实时条目。这样既不漏也不重，网关也不用缓存实时帧。after < earliestSeq − 1 回 resync；after > latestSeq 以 4409 关闭；历史请求失败或超时也回 resync。after 为 null 只收新数据。服务器离线、插件过旧或该类数据没被接受时，照常接受订阅并回 ready，不补也不回 resync。观看途中插件断线重连（含重启），或订阅后插件才上线：welcome 之后网关先发 start，再给每个订阅了 logs 或 events 的连接（不论当初带没带 after）发一次 resync，streams 是其中已被接受的那几种；面板用 REST 取最新一页，再带新游标 subscribe。发过 resync 的流，在该连接重新 subscribe 之前不转发实时帧，但它仍算订阅者，不因此发 stop。多个浏览器会同时来取历史，网关让同一台服务器在途的 history.request 不超过 onDemand.history.queueMax，多出的在网关排队，等满 requestDeadlineMs 才算超时。
- **on-demand-list** 服务器列表与总览的当前人数复用 snapshot.request { targets: ["status"] }，不新增消息；没有人观看时插件也照常先推 status 再回结果。由读列表的 API 请求触发，面板不用另外调用：同一台服务器的结果复用 onDemand.listStatus.cacheMs，正在被观看时直接用最近一帧 status，因此每台每分钟最多问一次。最多等 onDemand.listStatus.waitMs，等不到、离线或旧插件时 playerCount、maxPlayers、tps 为 null，不影响其他服务器。
- **on-demand-snapshot-read** 用 REST 读世界或插件列表时，如果本条插件连接上还没收到过这种快照，或最近一份已超过 onDemand.snapshotRead.cacheMs，网关先发 snapshot.request { targets: ["worlds"] 或 ["plugins"] }，收到快照再应答；同一种同时只发一次，后来的读取共用结果。最多等 onDemand.snapshotRead.waitMs，等不到就返回本条连接上最近的一份，没有则为空列表、asOf 为 null。以前连接留下的快照一律不用。telemetry 没被接受时不发请求，按没有快照应答。玩家名单不经 snapshot.request：由 watch.set 的 snapshots 带来，REST 只返回本条连接上最近的一份，面板以随后的 players 帧为准。
- **on-demand-hourly** stats.hourly：插件按 UTC 整点小时累计 onlineSeconds（服务器运行的秒数，不论是否连着云端）、playerPeak（最大同时在线人数）、playerSeconds（每位玩家在线秒数之和），进行中的小时要落盘，重启后接着累计。小时结束后在 onDemand.hourly.sendDelayMinMs 到 sendDelayMaxMs 之间随机延迟一次发出，避免所有服务器同时写库；没连上时在下次 welcome 之后把没 ack 的小时合成一帧补发，最多保留 keepHours 个小时。只发已结束的小时。网关写库成功后才 ack 信封 id；重复的 hourStart 各项取较大值，所以重发安全，重发时信封 id 可以不同。hourStart 在未来或早于 keepHours 之前的条目忽略，但仍然 ack。
- **on-demand-watch-state** watch_state 告诉浏览器数据现在的来源。只发给订阅了 logs、events 或 status 的连接：每次 ready 之后发一帧，变化时再发。同时满足多个时取靠前的：offline（服务器离线，日志和曲线显示「服务器已离线」）、upgrade_required（在线，但插件没有 on-demand，提示升级 UltiTools；命令与配置仍可用）、loading_history（正在给这个连接补历史）、minute（实际按每分钟上传）、live。minute 与 live 是整台服务器当前的档位，不是本连接请求的档位。没收到过 watch_state 说明网关是旧版，面板按原来的方式显示。
- **on-demand-panel** 面板：标签页隐藏满 onDemand.panel.hiddenStopMs 时退订 logs、events、status（保留 commands），重新可见时带游标再订阅；页面可见但 onDemand.panel.idleToMinuteMs 没有操作时发 watch { rate: "minute" }，一有操作发 watch { rate: "live" }；回到 live 后，把每分钟档期间 logs_skipped 报出的、落在当前可见范围内的那几段用 GET …/logs 补上，看不到的不补。watch_state 为 live 或 minute、且本连接已收到过至少两帧 status（第一帧可能是网关存的旧值；没有 telemetry 的服务器不会有第二帧）时，onDemand.panel.staleMs 内除了 pong 没收到任何帧，就断开并带游标重连。服务器从离线变为在线、以及收到 resync 时，也重取曲线。watch 只对当前连接有效，默认 live，重连后仍想要 minute 就在 subscribe 之后再发一次。旧网关会忽略 watch 并保持实时。
- **on-demand-unaffected** 上线、下线、error.report、settings.changed、命令、电源、配置、文件、备份、模块与玩家链接不受观看与否影响，保持原有的立即处理。连接关闭立即判离线；半开连接（没有关闭帧）可以改用低频核对来发现，但有人订阅、读列表或发起操作时，网关必须当场按最近一次 ping 和 gatewayIdleTimeoutMs 重新判断，不把过期的在线状态给人看。
- **feature-capabilities** 2.4.0 起新增的能力只表示「这个版本支持」：做好了就声明，开关关着也声明；没做的不声明。原有能力的声明方式不变。插件没声明时网关不发对应请求，接口回 409 capability_unavailable（details.capability 是能力名）。开关关着时，插件对该功能的请求回 disabled_by_config，details.setting 是要改的配置项全名。配置项 ultipanel.capabilities.monitoring 关着时，这些新的读取和扫描（server.info、server.scan、players.search、players.get、bans.list、world.settings.get）一律回 disabled_by_config；telemetry:performance 与 telemetry:plugin-details 不是请求，没有地方回错误，插件什么都不发，面板看能力列表里有没有 telemetry 来判断「关了」。给原有上行消息加的可选字段（第 4 节的表）只有双方都有对应能力名时才可以带：对方没接受就必须先去掉，旧网关遇到未知字段会拒收整帧。
- **feature-deadlines** 2.4.0 起新增的读接口（等待式：接口等到插件回答才响应）在网关最多等 timing.readDeadlineMs，原有的等待式接口仍是 requestDeadlineMs。写操作和扫描是异步式：接口立即回 202 与 opId，结果走 op_result，期限仍是 requestDeadlineMs。命令补全是 timing.completionDeadlineMs。全部至多一次（见 ③）；写操作超时或中途断线后，可能没有执行，也可能已经执行，面板提示先刷新再决定。
- **op-error-details** op_result.error 与命令的 error 可以带 details：插件在错误里带的 details 由网关转给面板，每个值不改；最多 16 个键，插件带的更多时网关只保留前 16 个，其余丢掉，不因此拒收插件的回答。disabled_by_config 一定带 details.setting。没有 details 时不出现这个键；升级前存下的结果也没有。
- **values-over-limit** 2.4.0 起新增的消息和字段里，插件给出的值超过上限时，由插件在发送前收窄，不得让整帧作废。显示用的文字（作者、版本、系统名、说明等）截断到上限，不截断在一个字符中间；数值按最接近的上限或下限发，例如 server.scan.result 的 durationMs 超过上限就发上限；时刻不按最近的上限发：firstSeenAt、lastSeenAt、createdAt 超出范围（上限是 9999 年底，再晚就写不成 ISO 时间）写 null，封禁的 expiresAt 超过上限就当永久，写 null；列表按该字段写明的顺序保留前面的，没写顺序的保留最先得到的。要拿来再次指认对象的值（世界名、编号、路径、文件名）和地址不能截断，截断后就指向别的东西：字段可以为 null 时写 null，否则去掉它所在的那一条。空文字而字段不收空文字时，同样写 null 或去掉。某一项另有写明的做法时以那一条为准。
- **page-cursor** 按 cursor 翻页的读取：cursor 由插件生成，面板只原样带回，不解析；nextCursor 为 null 表示没有下一页。cursor 认不出或已失效时插件回错误码 invalid_cursor，接口回 422 validation_failed，details.fields 里有 cursor 这一项，面板从第一页重读。total 是符合筛选条件的总数（players.search 按 query 与 filter，bans.list 按 query），与 cursor、limit 无关；数不出来，或 indexing 为 true 时写 null。
- **command-complete** 命令补全：页面在浏览器通道发 command.complete，网关转成同名的插件请求，再把回答作为 command_completions 只发给提问的那个连接（不要求它订阅了 commands）；不经 REST。input 是光标左边的文字，里面可能有密码：面板、网关与插件都不得把它写进命令历史、操作日志、日志流、错误上报或任何调试日志；补全器抛异常时，上报里不带输入。每个浏览器连接同时只有 1 个在途，新的顶掉还没发出的旧的；面板只认自己最后一次的 requestId。timing.completionDeadlineMs 内没有回答、服务器离线、超过频率上限、插件回任何错误（包括 disabled_by_config）时，网关不回任何帧，面板自己计时，当作没有建议。配置项 commands 关着时插件回 disabled_by_config；start 按收到的 input 原文计，input 开头有 / 时这个 / 也算一位；被封锁的命令得到空列表，它自己也不出现在建议里。超过 256 字的建议不发，建议没发全时 truncated 为 true。面板只有在能力列表里看到 commands:complete 才能发：旧网关把它当非法帧，invalidFrames.windowMs 内超过 invalidFrames.max 个就断开页面连接。
- **command-formatted** formatted 是同一份输出带格式的版本：与 output 行数相同，第 i 行各段的 text 连起来等于 output 的第 i 行；output 照旧必填。颜色一律写成小写的 #rrggbb，16 个标准颜色由插件换算；没设置的样式不写。click：open_url 只收小写 http:// 或 https:// 开头、不含空格与控制字符、最长 1000 字的地址；不符合 schema 的地址（太长、协议用了大写、带空格、别的协议）由插件一律去掉点击动作，正文照发；run_command 在面板上只填进输入框，不直接执行。悬停文字超长就截断，点击内容超长就去掉点击动作。两份合计放不进 commandOutputMaxBytes，或某一行超过 formattedSegmentsMaxItems 段时，整份去掉 formatted，不截半份。已登记敏感命令的参数在 output 与 formatted（包括悬停文字和点击内容）里都替换为 ***；替换的是原样出现的参数，别的插件改写过的（变成大写、只露出一部分）认不出来，这是已知限制。网关把它原样带进 command_result 与 CommandEntry。
- **performance-values** performance 是最近一分钟的负载：msptAvg、msptMax 是每 tick 毫秒数的平均与最高，保留两位小数；entities、loadedChunks 是全部世界合计，每分钟最多数一次。整个 performance 不出现，表示插件太旧，或那一分钟还没有这项数据；它在、而某个值为 null，表示服务器给不出这个值，不得写成 0。超过上限的值按上限发。网关原样带进 status 帧、metrics 帧与 GET …/metrics 的点。插件本机存的历史点同理：升级前的点没有 performance；连到没接受 telemetry:performance 的网关时，每个历史点都要先去掉它，否则整页被拒收。
- **plugin-details** plugins.snapshot 的 details：authors 是作者，website 只收 http 与 https 的地址、其他一律写 null，depends 与 softDepends 是必需与可选依赖，missing 是缺少的必需依赖；条数超过上限时只发前面的。notLoaded 是插件目录里有、却没有加载的 jar，单独成列、不混进 plugins，旧面板会把混进去的当成「已关闭的插件」。reason 判断不出时一律写 unknown；开服后才放进去的文件也写 unknown，并在 message 里说明。双方都有 telemetry:plugin-details 时，每个插件都带 details，顶层都带 notLoaded，没有内容就写空列表。不出现只有三种情形：插件太旧；整帧超过单帧上限被去掉（见 plugins-frame-bytes）；插件这次读不到插件目录。面板把不出现当作「不知道」，不当作「没有」。
- **server-info** server.info 不含 Java 启动参数：里面可能有密码，插件不得读取后放进任何字段。build、channel、testedPaper 取不到时写 null；testedPaper 是这个 UltiTools 版本声明支持的 Paper 构建。这些值一次开服期间不变，网关在同一条插件连接内复用第一次成功的回答。有没有新构建由云端查，插件不参与，结果在 GET …/info 的 update 里：只比同一个 Minecraft 版本的稳定构建，不建议换版本；每个 Cloudflare 机房对每个版本最多 6 小时查一次，查询失败后该机房 10 分钟内不再查；不是 Paper、没有构建号或查不到都是 unknown。
- **server-scan** server.scan 没有人要就不跑。插件把工作分到许多 tick，每 tick 只占很小一段时间，满 timing.scanLimitMs 必须停下并回已有的部分，complete 为 false。扫描中再次收到 server.scan 时不另开一次，等同一次扫描结束，对每个请求各回同一份结果。type 是带命名空间的编号：实体用实体编号，例如 minecraft:cow；方块实体（blockEntities，以及 top 里的方块实体）用方块编号，例如 minecraft:chest、minecraft:oak_sign。entities 含在线玩家。entities 与 blockEntities 按数量从多到少，种类超过上限时只发最多的那些；chunks 是实体加方块实体最多的区块，从多到少，top 是其中最多的几种。at 是该区块里一个实体或方块实体的位置，供传送用，取不到或超出范围时为 null。
- **feature-writable** bans.list 与 world.settings.get 的结果带 writable 和 setting：writable 表示服主有没有打开对应的写操作，setting 是那个写开关的配置项全名，不论开着还是关着都带。面板据此把按钮变灰并写明改哪一项，不必先试一次。名单和设置本身能不能读，只看 ultipanel.capabilities.monitoring。
- **feature-privacy** 玩家名册、封禁名单、世界设置和文件内容只在有人要时现取，云端不存。玩家 UUID、搜索词、世界名和文件路径只放查询参数或请求体，不放进 URL 路径。封禁、解封、改世界设置、保存世界、新建、改名、复制，每次操作写一行审计，只记对象和动作，不记封禁理由和文件内容。
- **players-directory** 玩家名册：所有进过服务器的人，按 UUID 识别，改名后只出现一次、用最后一次的名字。query 按名字查找，不分大小写，包含即可；为 null 时不筛选。sort 为 last_seen 时在线的在前，其余按最后上线时间从新到旧；为 name 时按名字排，不分大小写。indexing 为 true 表示插件还在建名册，结果可能不全，total 写 null，面板应说明并允许重读。名字不合玩家名的格式（太长或含空格）时 name 写 null，这个人照样列出。名册不含 IP 和位置。列表不含游玩时长，离线玩家要逐个读统计文件；只有 players.get 才有，playSeconds、deaths、playerKills、mobKills、sessions 读不到时为 null，pingMs 只在在线时有值，ban 是当前有效的封禁或 null。
- **players-bans** 封禁：按 UUID，离线玩家也能封。expiresAt 为 null 表示永久；不晚于当前时间的，接口直接回 422 validation_failed。到期的封禁不算封禁，不出现在名单里。bans.add 成功时在线的玩家立即被移出并看到理由，kicked 说明有没有人被移出；已被封禁时回 already_banned，不改原来的理由和期限。bans.remove 对游戏里加的封禁同样有效；没有封禁时回 not_banned。两者的开关是新配置项 ultipanel.capabilities.player-bans，默认关；名单不受它影响。名单按封禁时间从新到旧，不知道时间的排在最后。理由超过 256 字的由插件截断，空理由写 null；读不到的 name、reason、bannedBy、createdAt 为 null，不合玩家名格式的 name 也写 null，这条封禁照样列出。source 与 removable 给别的插件自己的封禁名单预留：第一版只报服务器自带的名单，一律是 { kind: server } 与 removable: true；面板写明其他插件可能另有名单。不含 IP 封禁与白名单。
- **worlds-settings** 世界设置：有哪些规则由插件上报，契约不列规则清单；type 为 integer 的规则可以带 min 与 max。PvP 已经单列为 pvp：服务器把它也做成规则时（Minecraft 26.3 是 minecraft:pvp），插件不把它放进 rules，只能用 target: pvp 修改。time、weather 为 null 表示这个世界没有这一项：下界没有时钟，下界和末地没有天气。world.settings.update 的 results 与 changes 同序同长：被接受的 { ok: true, code: null, message: null }，被拒的 ok 为 false 并带 code，保留旧值，不影响其他项。全部成功回 ok；有任何一项被拒回 partial（全部被拒也是）；世界不存在或开关关着才回 error。code：invalid_value（类型不对或超出范围）、unknown_setting（这台服务器没有这条规则，或这个世界没有这一项，例如改下界的天气）、managed_by_plugin（别的插件当场取消或改掉了这次修改）。时间和天气被取消时，服务器没有返回值告诉插件，所以插件每改一项都要读回核对，读回的不是要改成的值就回 managed_by_plugin。看一项成没成只看 ok，不从 code 推断。修改和保存的开关是新配置项 ultipanel.capabilities.world-settings，默认关；关着时仍可读。managed 列出由别的插件控制的值，by 是插件名，target 为 rule 时必须带 id、其他时不带；第一版一律报空列表，修改时遇到 managed_by_plugin 也不会因此列进来；别的插件事后才改回去的，插件发现不了，面板写明其他插件可能把设置改回去，改完重读显示服务器上的真实值。
- **files-manage** 文件的新建、改名（移动）、复制：目标已存在一律回 already_exists，什么都不改，绝不覆盖；上级目录不存在回 not_found。改名和复制只支持文件，来源是目录回 is_directory：目录里可能有受保护的文件，没法一次查清。保护名单对来源和目标都查：接口先查一次，命中回 403 path_protected（details.rule 是规则编号）；插件再查一次，先解析链接、再确认真实路径在可编辑目录内，不符回 path_not_allowed。结果的 path 是新文件的路径；version 是内容的 SHA-256，新建的空文件也有，面板可以直接打开编辑并保存；目录的 sizeBytes 与 version 为 null；改名和复制的来源大于 fileMaxBytes 时 version 也可以为 null，这种文件面板本来就打不开。开关沿用 ultipanel.capabilities.file-write，关着时回 disabled_by_config。不能删除文件夹。
- **full-frame-capabilities** files:transfer 与 schedule 的消息取满时要用到 1,048,576 字节的单帧。网关给这条连接的 welcome.limits.maxFrameBytes 小于 1,048,576 时，accepted 里不得有这两项能力，和去掉其他不接受的能力在同一步做；接口因此回 409 capability_unavailable。
- **files-transfer** 上传下载：一次传一个文件，最大 fileTransfer.maxFileBytes；云端只转发，不落盘、不写数据库。transferId 由插件随机生成，块的 index 从 0 起。除最后一块外每块必须正好是 fileTransfer.chunkBytes 个原始字节，最后一块是余下的部分；sizeBytes 为 0 时没有块，上传打开后直接提交。块的编号、长度不对或 data 解不开时回 invalid_message，这一块不算，传输还在。上传只收「下一块」或「刚收过的那一块」，后者直接回成功；下载的块可以重复要。每台服务器同时最多 fileTransfer.maxConcurrent 个传输，上传下载合计，再打开回 rate_limited。从打开或最近一次块请求起满 fileTransfer.idleMs 没有新的块请求（重发、重复要同一块也算）就作废；断线后全部作废。files.transfer.abort 立即作废并释放名额，双方都能发，对已经不在的传输也回成功。files.upload.commit 不论成败，传输都结束，被开关拒绝（disabled_by_config）也算。提交途中收到放弃，以提交为准，放弃仍回成功。已结束或作废的传输再用，或把下载的编号用在上传的请求上、反过来用，都回 transfer_not_found。上传只承诺结果，不规定插件怎么暂存：提交时核对总长度和 SHA-256，一致才让文件出现在目标路径，而且一出现就是完整的；没收齐或不符回 checksum_mismatch；作废、断线、重启之后不留残留。目标已存在（文件或目录）回 already_exists，绝不覆盖，打开时和提交时各查一次；上级目录不存在回 not_found。下载的内容以打开那一刻为准，途中文件被改不影响这一次；大于上限的文件回 file_too_large，details.maxBytes 是上限。保护名单同 files-manage：打开时接口先查，命中回 403 path_protected，插件再查一次，不符回 path_not_allowed，所以 .jar 不能上传。提交时插件要重新解析链接，确认真实路径仍在可编辑目录内、不在保护名单里，不符回 path_not_allowed；把文件放到目标路径的那一步本身不得覆盖已有的文件。下载归 ultipanel.capabilities.file-read，上传归 ultipanel.capabilities.file-write，打开、传块、提交时都查，关着回 disabled_by_config。
- **files-transfer-panel** 上传下载的浏览器一侧：打开的回答带 chunkBytes 与 chunkCount（sizeBytes 除以 chunkBytes 向上取整，0 字节的文件为 0），进度由浏览器自己算。块的编号放请求头 X-Chunk-Index，不放路径。两个块接口的正文都是原始字节（application/octet-stream），由接口和 data 的 base64 互转；请求体超过 fileTransfer.chunkBytes 回 413 payload_too_large。浏览器一次只发一块，等回答再发下一块；块请求超时或断网，可以原样重发同一块。块请求最多等 timing.requestDeadlineMs（feature-deadlines 的例外），打开和取消最多等 timing.readDeadlineMs，提交是异步式。上传前的 SHA-256 由浏览器算；下载收齐后浏览器也要核对，不符就丢掉并提示重试；核对完就调取消接口释放名额，不调要等 fileTransfer.idleMs。打开请求超时后才到的回答，网关可以替浏览器发 files.transfer.abort。提交已成功但回答丢了时，面板重读目录看文件在不在，不自动重传（重传会得到 already_exists）。等待式接口上，插件的 file_too_large、already_exists、disabled_by_config 回 409，transfer_not_found 回 404；插件回 rate_limited（已有 fileTransfer.maxConcurrent 个传输）时接口回 429，retryAfterSeconds 取 fileTransfer.idleMs 的秒数；请求被网关限流时也是 429，但 retryAfterSeconds 是窗口空出名额还要等的秒数，最少 1，这样的块请求到不了插件，不算有动静；invalid_message 回 422 validation_failed，details.fields 里是 header.x-chunk-index；其余回 502 server_operation_failed，details.reason 是插件的码。提交写一行审计，只记对象和动作。
- **schedule-tasks** 计划任务存在服务器上，由插件自己触发，断网也跑；云端不存任务内容。任务文件必须放在远程文件功能读不到也写不了的位置，否则改文件就能绕过 schedule 开关；具体路径由插件定。tasks 按新建的先后排列，最多 50 个，满了再新建回 schedule_limit。任务每改一次（保存、删除、在服务器上用命令停用），revision 加一；运行不改 revision。保存和删除带上读到的 revision，不符回 schedule_changed，什么都不改；编号不存在回 schedule_not_found。插件先查 schedule 开关和内容格式（invalid_message），再比 revision，然后查其余；其余几项之间的先后不承诺。任务文件坏了读不出时，schedule.list、schedule.save、schedule.delete、schedule.run 都回 internal_error，不当成空列表，也不覆盖那个文件。保存是整份替换，id 为 null 表示新建，编号由插件随机生成。新配置项 ultipanel.capabilities.schedule 默认关，只管从面板新建、修改、删除和手动运行：关着时这四种请求回 disabled_by_config，已有任务照跑，schedule.list 照常；writable 与 setting 说的就是它。schedule.list 和其他新的读接口一样，ultipanel.capabilities.monitoring 关着时回 disabled_by_config。含命令的任务保存时还要过 ultipanel.capabilities.commands 和命令封锁表，含重启的要过 ultipanel.capabilities.power-actions：开关关着回 disabled_by_config，details.setting 是关着的那一项，命中封锁表回 command_blocked；只有公告的任务都不需要。保存 enabled 为 false 的任务时，commands、power-actions 两个开关和命令封锁表都不查，只查 schedule 开关，否则关掉远程命令后，连停用这类任务都做不到；重新启用、到点运行和手动运行时都照查。命令开头的 / 可带可不带，同 command.execute。commandsEnabled、powerEnabled 是 commands、power-actions 两个开关现在的状态。restartSupported 每次读列表时现查：true 只表示 spigot.yml 的 restart-script 指的文件存在，不保证脚本能把服务器拉起来；false 时插件不会执行重启。它为 false 时照样可以保存，面板只提醒「没有找到启动脚本，框架不会执行重启」。要停掉全部任务不能依赖网络：插件提供控制台与管理员命令，把全部任务的 enabled 改成 false。新建、修改、删除、手动运行各写一行审计；审计和网关的操作记录只留对象和动作，不留命令正文。第一版没有 cron 表达式，也没有备份任务。
- **schedule-times** 计划任务的时间按服务器所在时区算。timezone 是 IANA 名，服务器给不出时为 null（例如系统只设了 GMT+8）；是浏览器的 Intl 不认识的名字时，面板当作 null，改用 utcOffsetMinutes；utcOffsetMinutes 是此刻的偏移，总有值，面板用它显示「服务器时间 UTC+8」。weekly 的 days 里 1 是周一、7 是周日，重复的只算一次；time 是当地时间。夏令时跳过的时刻取跳变后的第一刻（2:30 → 3:00），重复的时刻只在第一次执行。interval 以启用任务或改间隔的那一刻为起点，存在服务器上，重启不重新计时。nextRuns 是接下来最多 3 次的时刻，从早到晚，停用时为空列表；晚于时间上限（9999 年底）的不列。停机期间错过的不补跑。没人在线、服务器暂停时照常触发，但世界不走动，靠世界推进才见效的命令要等有人进服。
- **schedule-runs** 一次运行先整体查一遍：命令开关、命令封锁表、电源开关、启动脚本，以及 onlyWhenEmpty 时有没有人在线；只查任务用得到的，有一项不过就整个跳过，一个动作都不做，记 skipped。查过之后按 actions 的顺序派发。命令按面板发来的命令派发，走 command.execute 的全部检查，包括不可配置的限制和执行中的拒绝，到点和手动运行一样；执行中的拒绝和 command.execute 一样只是命令的输出，不算派发出错。announce 是纯文本，不解析颜色；restart 先提醒 warnMinutes 分钟再重启，0 表示马上。真正重启前再查一次，不符就不重启，outcome 记 failed，因为前面的动作可能已经做了：倒计时期间任务被删、被停用（包括在服务器上用命令停用全部），或被改成不含重启，reason 是 cancelled，到点和手动开始的都一样；手动运行时本来就停用的任务，不因此取消；改了任务的别的内容，不影响这次重启。电源开关已关是 power_disabled；启动脚本不在是 power_unsupported。任务已删时没有地方写 lastRun，只写服务器日志。中途出错就停，记 failed，后面的动作（含重启）不做。succeeded 只表示每个动作都派发成功，不表示命令达到了目的，界面文字不要写成「任务完成」；最后一个动作派发返回就算跑完，命令自己另开的后台活看不见。上一次还没跑完时，到点的这一次记 skipped、still_running。reason：players_online（有人在线）、commands_disabled、power_disabled、power_unsupported（没有启动脚本，不执行重启）、command_blocked、still_running、error（派发时出错）、cancelled（重启倒计时中被取消，只会出现在 lastRun，schedule.run 不回它）；succeeded 时为 null，skipped 与 failed 时必填。lastRun.at 是这一次开始或本该开始的时刻，message 是补充说明，超过 500 字由插件截断，没有时为 null；还没跑过的任务 lastRun 为 null。含重启的任务先存好 lastRun 再重启。schedule.run 手动运行：停用的任务也能跑，先做同一遍检查，开始执行就回 started: true，不等跑完，结果看 lastRun；没开始回 started: false 和同一套 reason，这时不改 lastRun。started 为 true 时 reason 为 null。

## 10. 升级请求与拒绝

插件连接 `wss://api.ultikits.com/v1/agent`，请求头：

| 用途 | 请求头 |
|---|---|
| authorization | `Authorization` |
| protocol | `X-UltiCloud-Protocol` |
| framework | `X-UltiCloud-Framework` |

判定顺序 `protocol → framework → credential → plan`：缺 `X-UltiCloud-Protocol`（v1 与 6.3.0 风格的握手都没有它）或值不在 `2` 里 → 426；缺 `X-UltiCloud-Framework` 或不是合法 Semver、或低于网关配置的最低版本 → 426；再验凭据，无效 → 401；再查套餐，服务器因超限停用 → 402。429 随时可能出现并带 `Retry-After`。`hello.protocol` 与升级头不一致时网关以 4426 关闭。

| 响应头 | 名称 |
|---|---|
| supportedProtocols | `X-UltiCloud-Protocol-Supported` |
| minFramework | `X-UltiCloud-Min-Framework` |
| retryAfter | `Retry-After` |

四种拒绝的响应体都是 `{ error: { code, message, requestId, details? } }`：

| 状态 | error.code | details | schema |
|---|---|---|---|
| 426 | `upgrade_required` | 必填 `{ supportedProtocols, minFramework }` | [schema](schemas/agent-rest/agentUpgrade.error.426.schema.json) |
| 401 | `invalid_credential` | 无 | [schema](schemas/agent-rest/agentUpgrade.error.401.schema.json) |
| 402 | `plan_limit` | 必填 `{ reason: "pro_expired_over_limit", graceEndedAt: ISO 时间, manageUrl: https URL }` | [schema](schemas/agent-rest/agentUpgrade.error.402.schema.json) |
| 429 | `rate_limited` | 无（等待秒数只在 `Retry-After` 头里） | [schema](schemas/agent-rest/agentUpgrade.error.429.schema.json) |

## 11. 浏览器通道

连接 `wss://api.ultikits.com/v1/servers/:serverId/live`（面板会话 Cookie + Origin）。平铺帧；`subscribe.streams` 是按流名的对象，可再次发送以增减流；补不上时网关发 `resync { streams }`，前端走 REST 拉快照后再订阅。

| 流 | 有序 | 订阅参数 | 承载的帧 |
|---|---|---|---|
| `logs` | 是（帧带 seq） | `{ after: seq \| null }` | `log`, `logs_skipped` |
| `events` | 是（帧带 seq） | `{ after: seq \| null }` | `player_event` |
| `status` | 否（只发最新值或结果） | `{}` | `presence`, `status`, `metrics`, `players`, `error_report` |
| `commands` | 否（只发最新值或结果） | `{}` | `command_status`, `command_result`, `command_completions`, `op_result`, `op.progress`, `backup_progress` |

- 有序流的数据帧带 `seq`；`log` 帧的 `seq` 等于本帧最后一行的 `seq`，可直接当 `after` 游标。控制帧 `ready`、`resync`、`watch_state` 不带 `stream`。
- 2.4.0 新增的可选字段：`command_result.error`、`command_status.error`、`config.update` 结果的 `reloadWarning`（已保存但模块没有重新加载）、`files.list` 结果的 `truncated`（列表不完整）、命令与异步操作的 `error.details`、`command_result.formatted`、指标点与状态的 `performance`。缺少时按没有这项信息处理：可能是旧网关，也可能是升级前存下的结果。
- 异步操作：`op_result` 的 `opId` 就是网关下发给插件的请求信封 `id`；同一 `opId` 在最终 `op_result` 之前可推多次 `op.progress`。`OpResult.kind`：`refresh`, `config.tree`, `config.entries`, `config.update`, `properties.update`, `files.list`, `files.read`, `files.write`, `files.delete`, `properties.get`, `player.action`, `server.scan`, `files.create`, `files.move`, `files.copy`, `bans.add`, `bans.remove`, `world.settings.update`, `world.save`, `files.upload.commit`, `schedule.save`, `schedule.delete`, `schedule.run`, `credential.rotate`。
- 心跳：浏览器每 30000 毫秒发文本帧 `ping`；75000 毫秒内没收到任何帧就断开，带各流 `after` 游标重连。

## 12. 校验器配置

- TS 侧：zod（`packages/contracts/src`）。
- 第二校验器：Ajv 8 的 Draft 2020-12 版本，两组配置都要与 zod 结论一致——format 开启（`ajv-formats`）与 format 关闭（`validateFormats: false`）。
- Java 侧推荐：在测试作用域用 networknt json-schema-validator，Draft 2020-12，不开 format 断言，用 JDK 正则。契约保证这种配置与 zod 结论一致：schema 里没有 `format` 关键字，`$ref` 都是文件内部的，每个 `pattern` 以 `^` 开头 `$` 结尾且只用可移植子集（显式字符类，没有前后行断言、`\p{}`、命名组、反向引用、`\d \w \s \b`）。兼容 Java 8 字节码的版本线由 P11 选定。
- 字符串长度：zod 按 UTF-16 码元计数，JSON Schema 按码点计数；只在接近上限且含四字节字符时结论不同，见语义 ⑱。

## 13. 已定的用户决定（2026-10-24）

- 正版验证与白名单不开放远程修改：`properties.update` 只接受 12 个可写键；`online-mode`、`white-list` 只读，`RESERVED_SECURITY_PROPERTY_KEYS` 与保留能力名 `properties:security` 只是扩展位，任何消息都不使用。
- 传送支持到在线玩家与到世界坐标两种目标；改游戏模式、踢出、传送都是结构化动作。
- 电源动作是结构化的 `server.power`，不经命令封锁表，框架配置默认关闭；开关经 `hello.settings` 与 `settings.changed` 上报，浏览器 `presence.powerActionsEnabled` 显示。
- 玩家链接用通用的身份证明语义，协议里不传任何密码。
- 敏感命令脱敏只作用于上云的日志、错误报告和聊天。
- 套餐超限停用：4402 / 402，保留凭据、每 15 分钟静默重试。

## 14. 按需上传（能力 `on-demand`，2.3.0 起）

没有人看时插件只保持连接；有人打开工作台时先传历史再传实时，最后一个人离开就停。规则在第 9 节的 `on-demand-*` 各条，常量在 `onDemand.*`。一次打开页面的顺序：

1. 面板 `GET …/logs`、`…/metrics`、`…/player-events` → 网关下发 `history.request` → 插件回 `history.request.result` → REST 应答。
2. 面板连上浏览器通道，带游标发 `subscribe` → 网关回 `ready`、`presence`、`watch_state`，同时向插件发 `watch.set { action: "start", snapshots: true, … }`。
3. 插件立即发四种快照，之后按档位发 `status`、`log.lines`、`player.join`、`player.leave`；网关补完游标之后的历史，再转发实时帧，不落库。
4. 有浏览器在 `ping`，网关就定期重发 `start`；最后一个订阅者离开时发 `stop`；两者都没有时插件到期自己停。
5. 观看中断后都靠 `resync` 接上：插件重连后，网关重发 `start` 并给订阅了日志或玩家进出的浏览器发 `resync`；浏览器休眠太久使观看到期时，网关也发 `resync`。面板取一次最新的 REST 快照，再带新游标 `subscribe`。
6. 世界与插件列表没有浏览器帧，由 REST 读取触发 `snapshot.request`（on-demand-snapshot-read）。

### 按需上传的新旧组合

| 组合 | 握手结果 | 表现 |
|---|---|---|
| 旧插件 + 新网关 | `accepted` 不含 `telemetry`、`logs`、`events:players` | 插件不发这三类数据；连接、命令、配置、文件、备份、错误报告照常；`watch_state` 为 `upgrade_required`，REST 的 `availability` 为 `upgrade_required` 且列表为空，服务器列表的人数为 null |
| 新插件 + 旧网关 | `accepted` 不含 `on-demand` | 插件按 2.2.0 的方式持续上传：不带 `seq`、玩家进出走 outbox、不发 `stats.hourly`；旧网关不会发新消息 |
| 旧面板 + 新网关 | 不涉及 | `subscribe` 就算开始观看，`ping` 就算续期，一直是 `live`；历史照原来的 REST 与游标取得；`resync` 按原来的方式处理，所以休眠恢复与插件重启后能自己接上；不认识的 `watch_state` 帧与 `availability` 字段被忽略；服务器离线时日志与曲线为空 |
| 新面板 + 旧网关 | 不涉及 | `watch` 被旧网关忽略，保持实时；收不到 `watch_state`、没有 `availability`，面板按原来的方式显示 |

### 频率上限

按滑动窗口计数，可以只放内存（持续发帧的连接不会休眠，清零不会被利用）。`error.report` 与 `player.link.create` 沿用网关各自的限制。除此之外表里没有的、插件主动发的类型，包括以后新增的，默认每条连接每 60 秒最多 60 帧，超出丢弃、连接保持。原有类型的行只适用于接受了 `on-demand` 的连接。

上传下载的块请求被网关限流时，接口回 429，`retryAfterSeconds` 是窗口真正空出名额的剩余秒数（最少 1），不是固定值；被拦下的块请求到不了插件，不算有动静，不会推迟传输作废。插件自己回 `rate_limited`（已有 2 个传输）时，`retryAfterSeconds` 填 60。

| 类型 | 通道 | 按什么计 | 窗口（秒） | 上限（帧） | 超出时 |
|---|---|---|---|---|---|
| `watch.set` | agent | 每台服务器 | 60 | 20 | 网关合并：只记最新的一份（被合并掉的 start 里有 snapshots: true 时，合并后的 start 也为 true），窗口有空位时再发；stop 发不出去时由到期兜底 |
| `history.request` | agent | 每台服务器 | 60 | 60 | 网关不下发，直接对面板回 rate_limited |
| `stats.hourly` | agent | 每台服务器 | 60 | 6 | 丢弃且不 ack，插件保留到下次 welcome 或下一个整点再发 |
| `status` | agent | 每台服务器 | 60 | 40 | 丢弃这一帧，连接保持；下一帧就是最新值 |
| `players.snapshot` | agent | 每台服务器 | 60 | 40 | 丢弃这一帧，连接保持 |
| `plugins.snapshot` | agent | 每台服务器 | 60 | 40 | 丢弃这一帧，连接保持 |
| `worlds.snapshot` | agent | 每台服务器 | 60 | 40 | 丢弃这一帧，连接保持 |
| `log.lines` | agent | 每台服务器 | 60 | 150 | 丢弃这一帧，连接保持，按 seq 向浏览器发 logs_skipped；行数另受 RUNTIME_CHECKS log-rate 限制 |
| `player.join` | agent | 每台服务器 | 60 | 300 | 丢弃这一帧，连接保持；seq 出现空档，面板用历史补齐 |
| `player.leave` | agent | 每台服务器 | 60 | 300 | 丢弃这一帧，连接保持；seq 出现空档，面板用历史补齐 |
| `command.complete` | agent | 每台服务器 | 60 | 300 | 网关不下发，也不回帧 |
| `command.complete` | browser | 每条连接 | 60 | 120 | 忽略这一帧，不回帧，连接保持 |
| `server.info` | agent | 每台服务器 | 60 | 6 | 网关不下发，接口对面板回 429 rate_limited |
| `server.scan` | agent | 每台服务器 | 60 | 6 | 网关不下发，接口对面板回 429 rate_limited |
| `players.search` | agent | 每台服务器 | 60 | 30 | 网关不下发，接口对面板回 429 rate_limited |
| `players.get` | agent | 每台服务器 | 60 | 60 | 网关不下发，接口对面板回 429 rate_limited |
| `bans.list` | agent | 每台服务器 | 60 | 30 | 网关不下发，接口对面板回 429 rate_limited |
| `bans.add` | agent | 每台服务器 | 60 | 30 | 网关不下发，接口对面板回 429 rate_limited |
| `bans.remove` | agent | 每台服务器 | 60 | 30 | 网关不下发，接口对面板回 429 rate_limited |
| `world.settings.get` | agent | 每台服务器 | 60 | 30 | 网关不下发，接口对面板回 429 rate_limited |
| `world.settings.update` | agent | 每台服务器 | 60 | 30 | 网关不下发，接口对面板回 429 rate_limited |
| `world.save` | agent | 每台服务器 | 60 | 6 | 网关不下发，接口对面板回 429 rate_limited |
| `files.create` | agent | 每台服务器 | 60 | 60 | 网关不下发，接口对面板回 429 rate_limited |
| `files.move` | agent | 每台服务器 | 60 | 60 | 网关不下发，接口对面板回 429 rate_limited |
| `files.copy` | agent | 每台服务器 | 60 | 60 | 网关不下发，接口对面板回 429 rate_limited |
| `files.download.chunk` | agent | 每台服务器 | 60 | 300（与 `files.upload.chunk` 合计） | 网关不下发，接口对面板回 429 rate_limited |
| `files.upload.chunk` | agent | 每台服务器 | 60 | 300（与 `files.download.chunk` 合计） | 网关不下发，接口对面板回 429 rate_limited |
| `files.download.open` | agent | 每台服务器 | 60 | 60 | 网关不下发，接口对面板回 429 rate_limited |
| `files.upload.open` | agent | 每台服务器 | 60 | 60 | 网关不下发，接口对面板回 429 rate_limited |
| `files.upload.commit` | agent | 每台服务器 | 60 | 60 | 网关不下发，接口对面板回 429 rate_limited |
| `files.transfer.abort` | agent | 每台服务器 | 60 | 60 | 网关不下发，接口对面板回 429 rate_limited；插件发来的超出时丢弃，连接保持 |
| `schedule.list` | agent | 每台服务器 | 60 | 30 | 网关不下发，接口对面板回 429 rate_limited |
| `schedule.save` | agent | 每台服务器 | 60 | 30 | 网关不下发，接口对面板回 429 rate_limited |
| `schedule.delete` | agent | 每台服务器 | 60 | 30 | 网关不下发，接口对面板回 429 rate_limited |
| `schedule.run` | agent | 每台服务器 | 60 | 30 | 网关不下发，接口对面板回 429 rate_limited |
| `watch` | browser | 每条连接 | 60 | 20 | 忽略这一帧，保持上一次的档位，连接保持 |

## 15. 2.4.0 起新增的功能

每项功能一个能力名，插件做好哪项声明哪项，不必同一个版本全部做完。规则在第 9 节，字段在各 schema。握手与原有的下行请求没有加任何字段。

| 能力 | 从哪一版起 | 消息或字段 | 规则（第 9 节） |
|---|---|---|---|
| `commands:complete` | 2.4.0 | `command.complete` | command-complete |
| `telemetry:performance` | 2.4.0 | `status performance`, `history.request.result data.points[].performance` | performance-values |
| `telemetry:plugin-details` | 2.4.0 | `plugins.snapshot plugins[].details`, `plugins.snapshot notLoaded` | plugin-details |
| `server:info` | 2.4.0 | `server.info` | server-info |
| `server:scan` | 2.4.0 | `server.scan` | server-scan |
| `commands:formatted` | 2.4.0 | `command.result data.formatted` | command-formatted |
| `players:directory` | 2.4.0 | `players.search`, `players.get` | players-directory |
| `players:bans` | 2.4.0 | `bans.list`, `bans.add`, `bans.remove` | players-bans |
| `worlds:settings` | 2.4.0 | `world.settings.get`, `world.settings.update`, `world.save` | worlds-settings |
| `files:manage` | 2.4.0 | `files.create`, `files.move`, `files.copy` | files-manage |
| `files:transfer` | 2.5.0 | `files.download.open`, `files.download.chunk`, `files.upload.open`, `files.upload.chunk`, `files.upload.commit`, `files.transfer.abort` | files-transfer、files-transfer-panel |
| `schedule` | 2.5.0 | `schedule.list`, `schedule.save`, `schedule.delete`, `schedule.run` | schedule-tasks、schedule-times、schedule-runs |

### 2.4.0 起新增功能的新旧组合

| 组合 | 表现 |
|---|---|
| 旧插件 + 新网关 | 插件没声明能力，网关不发；接口回 409 `capability_unavailable`，`details.capability` 是能力名 |
| 新插件 + 旧网关 | 网关不接受该能力；插件不得发新消息，也不得在原有消息里带新字段 |
| 旧面板 + 新网关 | 旧面板忽略不认识的字段和帧，界面不变 |
| 新面板 + 旧网关或旧插件 | `GET /v1/servers/:serverId` 的 `capabilities` 里没有能力名，面板不显示入口，或提示升级 UltiTools |
