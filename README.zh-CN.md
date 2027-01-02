<!-- markdownlint-disable MD013 MD033 MD041 -->
<p align="center"><picture><source media="(prefers-color-scheme: dark)" srcset=".github/assets/readme/banner-dark.svg"><img src=".github/assets/readme/banner-light.svg" width="100%" alt="UltiTools"></picture></p>

<p align="center"><strong>写 Paper 插件用的 Java 框架</strong><br>你只写功能。注册命令、存数据、按玩家的语言发消息，都交给 UltiTools。</p>

<p align="center"><strong><a href="#写一个模块">写一个模块</a> &nbsp;·&nbsp; <a href="#在已有插件里用">在已有插件里用</a></strong><br>
<a href="https://central.sonatype.com/artifact/com.ultikits/UltiTools-API/7.19.0">Maven Central</a> · Paper 1.21.8 到 26.3 · Java 21 或更新 · MIT · <a href="https://dev.ultikits.com/zh/guide/introduction">文档</a> · <a href="README.md">English</a></p>

## 从头到尾写一个举报功能

玩家输入 `/report Steve 偷了我的钻石`，管理员用 `/report list` 查看，用 `/report clear Steve` 清除。下面一个方法就是一条命令。

```java
@CmdExecutor(alias = "report")
public class ReportCommand extends BaseCommandExecutor {
    @Autowired private UltiToolsPlugin plugin;
    @Autowired private Messages messages;

    @RunAsync
    @CmdCD(30)
    @CmdMapping(format = "<player> <reason...>")
    public void report(@CmdSender CommandSender sender, @CmdParam("player") Player player,
                       @CmdParam("reason") String reason) {
        if (reason.isBlank()) {
            throw Refusal.of(messages.text("report.no-reason"));
        }
        reports().insert(new Report(player.getName(), reason));
        messages.sendPath(sender, "report.saved", Arg.string("player", player.getName()));
    }

    @RunAsync
    @CmdMapping(format = "list", permission = "report.staff")
    public void list(@CmdSender CommandSender sender) {
        for (Report report : reports().query().orderByDesc("created").limit(5).list()) {
            messages.sendPath(sender, "report.line",
                    Arg.string("player", report.getPlayer()),
                    Arg.string("reason", report.getReason()));
        }
    }

    @RunAsync
    @CmdConfirm
    @CmdMapping(format = "clear <player>", permission = "report.staff")
    public void clear(@CmdSender CommandSender sender, @CmdParam("player") String player) {
        int removed = reports().query().where("player").eq(player).delete();
        messages.sendPath(sender, "report.cleared", Arg.number("count", removed));
    }

    private DataOperator<Report> reports() {
        return plugin.getDataOperator(Report.class);
    }
}
```

在游戏里，`/report`、`/report list` 和 `/report clear Steve` 显示的是（确认窗口是接受可选资源包后的样子）：

<p align="center">
<img src=".github/assets/readme/report-chat-zh.webp" width="452" align="top" alt="聊天栏：两条对 Steve 的举报已保存，接着列出两条举报的理由">
<img src=".github/assets/readme/report-confirm-zh.webp" width="376" align="top" alt="确认窗口，问要不要执行 /report clear Steve，下面是「是」和「否」两个按钮">
</p>

<details><summary><strong>Report.java</strong>：一个类就是一张表</summary>

```java
@Table("player_reports")
public class Report extends BaseDataEntity<String> {
    @Column("player") private String player;
    @Column("reason") private String reason;
    @Column(value = "created", type = "BIGINT") private long created;
    // 构造方法和 getter
}
```

</details>

<details><summary><strong>messages/zh.yml</strong>：玩家看到的文字</summary>

```yaml
report:
  saved: '<green>谢谢！你对 <player> 的举报已保存。</green>'
  no-reason: '<red>请写上理由。</red>'
  line: '<gold><player></gold>：<reason>'
  cleared: '已删除 <count> 条举报'
```

英文写在 `messages/en.yml`，玩家看到的是自己客户端的语言。

</details>

| 你写的 | UltiTools 做的 |
| --- | --- |
| `<player> <reason...>` | 补全玩家名，玩家不在线就直接拒绝 |
| `@CmdCD(30)` | 同一玩家 30 秒内不能再举报，被拒绝的那次不算 |
| `@CmdConfirm` | 先弹窗问「是」还是「否」 |
| `@RunAsync` | 读写数据库不占用服务器主线程 |
| `@Table` | 在 SQLite 或 MySQL 里建表，或者存成 JSON 文件，用哪种由服主选 |

[完整源码和测试](examples/demo-module/)。import 由 IDE 自动补上。

## 还能帮你做什么

**[配置](https://dev.ultikits.com/zh/guide/essentials/config-file)**：给字段加注解，比如 `@Range(min = 1, max = 5) int repeat`。UltiTools 会生成带注释的 YAML 文件，并检查服主填的值。

**可靠的数据**：加上 `@Transactional`，几次写入要么全部成功，要么全部撤回，三种存储都支持。SQLite 和 JSON 的数据每天备份一次，更新前也会备份。→ [数据存储](https://dev.ultikits.com/zh/guide/essentials/data-storage#data-snapshots) · [事务](https://dev.ultikits.com/zh/guide/advanced/declarative-transactions)

**少写组装代码**：包里的服务、监听器和 `@Scheduled` 定时任务会自动找到，用 `@Autowired` 连起来，停用时自动清理。→ [依赖注入](https://dev.ultikits.com/zh/guide/advanced/ioc-container) · [定时任务](https://dev.ultikits.com/zh/guide/advanced/scheduled-tasks)

**玩家功能**：开小游戏时先收起玩家的背包，结束后原样归还，中途崩服也不丢。各种开关集中在一个 `/settings` 页面。一个注解就能提供 PlaceholderAPI 变量。→ [背包保管](https://dev.ultikits.com/zh/guide/advanced/player-holds) · [玩家开关](https://dev.ultikits.com/zh/guide/advanced/player-toggles) · [占位符](https://dev.ultikits.com/zh/guide/advanced/placeholders)

**[测试](https://dev.ultikits.com/zh/guide/advanced/testing)**：`@UltiToolsTest` 在 JUnit 里启动框架，测试可以直接执行 `/report` 并检查回复，不用开服务器。测试包 `com.ultikits:ultitools-testkit:7.19.0` 还是实验功能，需要 JDK 25。

## 玩家能点的界面

用 Java 描述一个页面：卡片、标签页、表格、图表、表单。UltiTools 负责画出来，告诉你玩家点了什么，再刷新页面。

<p align="center">
<img src=".github/assets/readme/form.webp" width="363" align="top" alt="带文本框、滑块、开关和选项的表单">
<img src=".github/assets/readme/date.webp" width="444" align="top" alt="日期选择器">
<img src=".github/assets/readme/pie.webp" width="351" align="top" alt="带图例的饼图">
<img src=".github/assets/readme/table.webp" width="461" align="top" alt="有一行高亮的表格">
</p>

接受可选资源包的玩家会看到上面的面板，其他玩家看到原版样式的对话框。组件页还是实验功能，以后可能调整。→ [组件页](https://dev.ultikits.com/zh/guide/advanced/layout-pages) · [全部组件](https://dev.ultikits.com/zh/guide/advanced/layout-components)

## 快速开始

写模块和在已有插件里用，命令、数据、消息、配置、定时任务和界面的写法都一样。

| | 模块 | 已有插件 |
| --- | --- | --- |
| 主类 | `extends UltiToolsPlugin` | `extends JavaPlugin` |
| JAR 放在 | `plugins/UltiTools/plugins/` | `plugins/` |
| 取数据 | `plugin.getDataOperator(Report.class)` | `UltiToolsAPI.getDataOperator(plugin, Report.class)` |

两种方式都需要两个依赖：UltiTools-API 和 Paper API，还要 JDK 21 或更新版本。

<details><summary><strong>pom.xml</strong>：可以直接复制的依赖</summary>

```xml
<repositories>
    <repository><id>papermc</id><url>https://repo.papermc.io/repository/maven-public/</url></repository>
</repositories>
<dependencies>
    <dependency>
        <groupId>com.ultikits</groupId><artifactId>UltiTools-API</artifactId>
        <version>7.19.0</version><scope>provided</scope>
    </dependency>
    <dependency>
        <groupId>io.papermc.paper</groupId><artifactId>paper-api</artifactId>
        <version>1.21.8-R0.1-SNAPSHOT</version><scope>provided</scope>
    </dependency>
</dependencies>
```

在 `<properties>` 里设置 `<maven.compiler.release>21</maven.compiler.release>`。用 Gradle 时，两个依赖都写 `compileOnly`。不要把它们打进你的 JAR。

这样编译出来的一个 JAR，能在所有支持的 Paper 版本上运行。如果只在 Paper 26.3 上运行，可以改用 `paper-api` `26.3.build.258-stable` 和 release `25`。

</details>

### 写一个模块

1. 新建主类，里面可以什么都不写。

   ```java
   package com.example.reports;

   @UltiToolsModule
   public class ReportsModule extends UltiToolsPlugin { }
   ```

2. 新建 `src/main/resources/plugin.yml`。

   ```yaml
   name: Reports
   version: '1.0.0'
   main: com.example.reports.ReportsModule
   api-version: 71300
   ```

   这里的 `api-version` 是模块支持的最低 UltiTools 版本，不是 Paper 版本。`71300` 表示 7.13.0。

3. 把上面的两个举报类放进同一个包，文字存为 `src/main/resources/messages/zh.yml`，英文版存为 `en.yml`。
4. 运行 `mvn package`，把 JAR 放进[装好 UltiTools 的服务器](#服主安装)的 `plugins/UltiTools/plugins/`，重启后输入 `/report`。

想让服主把 JAR 像普通插件一样直接放进 `plugins/`，再加两个小文件就行。→ [放进 `plugins/` 的模块](https://dev.ultikits.com/zh/guide/advanced/modules-in-plugins)

想直接生成项目：先 `npm install -g @ultikits/cli`，再运行 `ultikits create`。→ [完整教程](https://dev.ultikits.com/zh/guide/quick-start)

### 在已有插件里用

`JavaPlugin` 不用换，改三处：

1. 在 `plugin.yml` 里加 `depend: [UltiTools]`。
2. 在 `onEnable()` 里调用 `UltiToolsAPI.connect(this);`。
3. 在 `onDisable()` 里调用 `UltiToolsAPI.disconnect(this);`。

之后 UltiTools 会找到主类所在包及其子包里的命令和服务，所以把 `ReportCommand` 和 `Report` 放在那里。上面的举报命令只要把注入的 `UltiToolsPlugin` 换成 `JavaPlugin`，再按表格里的写法取数据。→ [完整教程](https://dev.ultikits.com/zh/guide/advanced/external-plugin-api) · [示例工程](examples/external-plugin/)

## 服主安装

1. 使用下面任一版本的 **Paper**：1.21.8、1.21.10、1.21.11 配 **Java 21 或更新**，26.1.2、26.2、26.3 配 **Java 25**。→ [测试过的构建](COMPATIBILITY.md#support-matrix)
   不支持 Spigot。
2. 把 [`UltiTools-API-7.19.0.jar`](https://github.com/UltiKits/UltiTools-Reborn/releases/tag/v7.19.0) 放进 `plugins/`，启动服务器。第一次启动要联网下载运行库。
3. 模块放进 `plugins/UltiTools/plugins/`，然后重启。`/ul list` 会列出已加载的模块，以及没加载的原因。

更换 JAR 后一定要重启，`/ul reload` 只重新读取配置和文字。→ [浏览模块](https://doc.ultikits.com/module/)

## 开发工具

- `mvn com.ultikits:ultitools-maven-plugin:2.1.0:docs`：把错误码说明和升级说明存到本地，离线可查，也可以给 AI 助手看。
- `mvn com.ultikits:ultitools-maven-plugin:2.1.0:check-migration`：找出你代码里因升级而移动或删除的类。
- 控制台出现 `[ULTI-…]` 时，到[错误码列表](https://dev.ultikits.com/zh/guide/reference/errors)查原因和修法。

## 兼容性

公开接口删除前，至少提前一个次版本标记弃用。实验接口有单独标记，可能更早改动。→ [兼容政策](COMPATIBILITY.md) · [从 6.x 升级](https://dev.ultikits.com/zh/guide/advanced/upgrading-to-7) · [发布说明](https://dev.ultikits.com/zh/guide/release-notes/7.19.0)

## 社区

在 [QQ 群](https://qm.qq.com/q/i5GeDH6a7C)或 [Discord](https://discord.gg/rXCSNSc) 提问。发现缺陷请提 [Issue](https://github.com/UltiKits/UltiTools-Reborn/issues)，写上 UltiTools、Paper 和 Java 的版本。

[参与贡献](CONTRIBUTING.md) · [安全问题](SECURITY.md) · [MIT 许可证](LICENSE)
