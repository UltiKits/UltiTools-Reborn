<!-- markdownlint-disable MD013 MD033 MD041 -->
<p align="center"><picture><source media="(prefers-color-scheme: dark)" srcset=".github/assets/readme/banner-dark.svg"><img src=".github/assets/readme/banner-light.svg" width="100%" alt="UltiTools"></picture></p>

<p align="center"><strong>A Java framework for Paper plugins</strong><br>You write the feature. UltiTools registers commands, stores data and sends each player messages in their own language.</p>

<p align="center"><strong><a href="#write-a-module">Write a module</a> &nbsp;·&nbsp; <a href="#use-it-in-your-own-plugin">Use it in your own plugin</a></strong><br>
<a href="https://central.sonatype.com/artifact/com.ultikits/UltiTools-API/7.19.0">Maven Central</a> · Paper 1.21.8 to 26.3 · Java 21 or newer · MIT · <a href="https://dev.ultikits.com/guide/introduction">Docs</a> · <a href="README.zh-CN.md">简体中文</a></p>

## A player report system, start to finish

Players run `/report Steve took my diamonds`. Staff run `/report list` and `/report clear Steve`. Each method below is one of those commands.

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

In game, this is what `/report`, `/report list` and `/report clear Steve` show (the confirm window is pictured with the optional resource pack):

<p align="center">
<img src=".github/assets/readme/report-chat-en.webp" width="452" align="top" alt="Chat: two reports about Steve are saved, then the list shows both reasons">
<img src=".github/assets/readme/report-confirm-en.webp" width="376" align="top" alt="Window that asks whether to run /report clear Steve, with Yes and No buttons">
</p>

<details><summary><strong>Report.java</strong>: one class is one table</summary>

```java
@Table("player_reports")
public class Report extends BaseDataEntity<String> {
    @Column("player") private String player;
    @Column("reason") private String reason;
    @Column(value = "created", type = "BIGINT") private long created;
    // constructors and getters
}
```

</details>

<details><summary><strong>messages/en.yml</strong>: what players read</summary>

```yaml
report:
  saved: '<green>Thanks! Your report about <player> was saved.</green>'
  no-reason: '<red>Please add a reason.</red>'
  line: '<gold><player></gold>: <reason>'
  cleared: 'Reports removed: <count>'
```

Add `messages/zh.yml` and Chinese players read Chinese.

</details>

| You wrote | UltiTools does |
| --- | --- |
| `<player> <reason...>` | Completes player names and refuses a player who is not online |
| `@CmdCD(30)` | Makes a player wait 30 seconds between reports. A refused one does not count |
| `@CmdConfirm` | Asks yes or no in a dialog first |
| `@RunAsync` | Keeps database work off the server thread |
| `@Table` | Creates a SQLite or MySQL table, or JSON files. The server owner picks which |

[Full source and tests](examples/demo-module/). Your IDE adds the imports.

## What else is in the box

**[Settings](https://dev.ultikits.com/guide/essentials/config-file).** Annotate a field such as `@Range(min = 1, max = 5) int repeat`. UltiTools writes the YAML file with your comments and checks the values.

**Data you can trust.** `@Transactional` saves several writes together or not at all, on all three storage types. SQLite and JSON data is copied once a day and before an update. → [Data storage](https://dev.ultikits.com/guide/essentials/data-storage#data-snapshots) · [Transactions](https://dev.ultikits.com/guide/advanced/declarative-transactions)

**Less wiring.** Services, listeners and `@Scheduled` tasks in your package are found, connected with `@Autowired` and cleaned up when your code stops. → [Services](https://dev.ultikits.com/guide/advanced/ioc-container) · [Tasks](https://dev.ultikits.com/guide/advanced/scheduled-tasks)

**Player features.** Put an inventory aside for a minigame and give it back, even after a crash. Show all on/off choices on one `/settings` page. Offer PlaceholderAPI values. → [Player holds](https://dev.ultikits.com/guide/advanced/player-holds) · [Toggles](https://dev.ultikits.com/guide/advanced/player-toggles) · [Placeholders](https://dev.ultikits.com/guide/advanced/placeholders)

**[Tests](https://dev.ultikits.com/guide/advanced/testing).** `@UltiToolsTest` starts the framework inside JUnit, so a test can run `/report` and read the reply. No server needed. The test kit, `com.ultikits:ultitools-testkit:7.19.0`, is experimental and needs JDK 25.

## Screens players can click

Describe a page in Java: cards, tabs, tables, charts, forms. UltiTools draws it, tells you what was clicked and redraws it.

<p align="center">
<img src=".github/assets/readme/form.webp" width="363" align="top" alt="Form with a text field, a slider, a switch and a choice">
<img src=".github/assets/readme/date.webp" width="444" align="top" alt="Date picker">
<img src=".github/assets/readme/pie.webp" width="351" align="top" alt="Pie chart with a legend">
<img src=".github/assets/readme/table.webp" width="461" align="top" alt="Table with a highlighted row">
</p>

Players who accept an optional resource pack see these panels. Everyone else gets a plain Minecraft dialog. Component pages are experimental and may still change. → [Component pages](https://dev.ultikits.com/guide/advanced/layout-pages) · [All components](https://dev.ultikits.com/guide/advanced/layout-components)

## Quick start

Commands, data, messages, settings, tasks and screens work the same in a module and in your own plugin.

| | Module | Your own plugin |
| --- | --- | --- |
| Main class | `extends UltiToolsPlugin` | `extends JavaPlugin` |
| JAR goes in | `plugins/UltiTools/plugins/` | `plugins/` |
| Get stored data | `plugin.getDataOperator(Report.class)` | `UltiToolsAPI.getDataOperator(plugin, Report.class)` |

Both need two dependencies, UltiTools-API and the Paper API, and JDK 21 or newer.

<details><summary><strong>pom.xml</strong>: dependencies to copy</summary>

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

Set `<maven.compiler.release>21</maven.compiler.release>` in `<properties>`. With Gradle, use `compileOnly` for both. Do not pack them into your JAR.

A JAR built this way runs on every supported Paper version. If yours only has to run on Paper 26.3, you can use `paper-api` `26.3.build.258-stable` and release `25` instead.

</details>

### Write a module

1. Add a main class. It can stay empty.

   ```java
   package com.example.reports;

   @UltiToolsModule
   public class ReportsModule extends UltiToolsPlugin { }
   ```

2. Add `src/main/resources/plugin.yml`.

   ```yaml
   name: Reports
   version: '1.0.0'
   main: com.example.reports.ReportsModule
   api-version: 71300
   ```

   Here `api-version` is the oldest UltiTools your module runs on, not the Paper version. `71300` means 7.13.0.

3. Add the two report classes to the same package, and the messages as `src/main/resources/messages/en.yml`.
4. Run `mvn package` and put the JAR in `plugins/UltiTools/plugins/` on a [server with UltiTools](#for-server-owners). Restart and run `/report`.

Want server owners to put your JAR straight into `plugins/`, like an ordinary plugin? Add two small files. → [Modules in `plugins/`](https://dev.ultikits.com/guide/advanced/modules-in-plugins)

Prefer a generator? `npm install -g @ultikits/cli`, then `ultikits create`. → [Full guide](https://dev.ultikits.com/guide/quick-start)

### Use it in your own plugin

Keep your `JavaPlugin` and change three things:

1. Add `depend: [UltiTools]` to `plugin.yml`.
2. Call `UltiToolsAPI.connect(this);` in `onEnable()`.
3. Call `UltiToolsAPI.disconnect(this);` in `onDisable()`.

UltiTools then finds the commands and services in your main class's package and its subpackages, so put `ReportCommand` and `Report` there. In `ReportCommand`, inject `JavaPlugin` instead of `UltiToolsPlugin` and get the data as the table shows. → [Full guide](https://dev.ultikits.com/guide/advanced/external-plugin-api) · [Example project](examples/external-plugin/)

## For server owners

1. Use one of these **Paper** versions: 1.21.8, 1.21.10 or 1.21.11 with **Java 21 or newer**, or 26.1.2, 26.2 or 26.3 with **Java 25**. → [Tested builds](COMPATIBILITY.md#support-matrix)
   Spigot is not supported.
2. Put [`UltiTools-API-7.19.0.jar`](https://github.com/UltiKits/UltiTools-Reborn/releases/tag/v7.19.0) in `plugins/` and start the server. The first start downloads libraries.
3. Put modules in `plugins/UltiTools/plugins/` and restart. `/ul list` shows what loaded and why something did not.

Always restart after changing a JAR. `/ul reload` only reloads settings and messages. → [Browse modules](https://doc.ultikits.com/en/module/)

## Developer tools

- `mvn com.ultikits:ultitools-maven-plugin:2.1.0:docs` saves the error and upgrade notes for offline use, or for your AI agent.
- `mvn com.ultikits:ultitools-maven-plugin:2.1.0:check-migration` finds classes in your code that an upgrade moved or removed.
- Look up any `[ULTI-…]` code from the console in the [error reference](https://dev.ultikits.com/guide/reference/errors).

## Compatibility

A public API is deprecated for at least one minor version before it is removed. Experimental APIs are marked and can change sooner. → [Compatibility policy](COMPATIBILITY.md) · [Coming from 6.x](https://dev.ultikits.com/guide/advanced/upgrading-to-7) · [Release notes](https://dev.ultikits.com/guide/release-notes/7.19.0)

## Community

Ask in [Discord](https://discord.gg/rXCSNSc) or the [QQ group](https://qm.qq.com/q/i5GeDH6a7C). Report bugs in [Issues](https://github.com/UltiKits/UltiTools-Reborn/issues) with your UltiTools, Paper and Java versions.

[Contributing](CONTRIBUTING.md) · [Security](SECURITY.md) · [MIT License](LICENSE)
