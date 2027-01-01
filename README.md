<!-- markdownlint-configure-file {"MD013":{"line_length":240,"code_blocks":false,"tables":false},"MD033":{"allowed_elements":["details","summary","table","tr","th","td"]}} -->
<!-- markdownlint-disable MD033 -->
<!-- markdownlint-disable-next-line MD041 -->
<p align="center"><img src="https://github.com/UltiKits/UltiTools-Reborn/assets/62180110/f5e8e7d3-e97d-4d37-a9ab-ba3722dc6faa" width="120" height="120" alt="UltiTools logo"></p>
<h1 align="center">UltiTools-API</h1>
<p align="center">UltiTools-API is a Paper plugin framework: write your feature as a module that UltiTools loads, or connect an existing Paper plugin to use its commands, dependency injection, data storage and messages.<br>
<a href="#write-an-ultitools-module">Write a module</a> · <a href="#already-have-a-paper-plugin">Use it from your own plugin</a></p>
<p align="center">
  <a href="https://central.sonatype.com/artifact/com.ultikits/UltiTools-API/7.16.0"><img src="https://img.shields.io/badge/Maven_Central-7.16.0-blue?style=flat-square" alt="Maven Central: 7.16.0"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-green?style=flat-square" alt="MIT license"></a>
  <img src="https://img.shields.io/badge/Paper-26.3-blue?style=flat-square" alt="Paper 26.3">
  <img src="https://img.shields.io/badge/Java-25-orange?style=flat-square" alt="Java 25">
  <a href="https://deepwiki.com/UltiKits/UltiTools-Reborn"><img src="https://deepwiki.com/badge.svg" alt="Ask DeepWiki"></a>
</p>
<p align="center">
  <a href="https://qm.qq.com/q/i5GeDH6a7C"><img src="https://img.shields.io/badge/QQ-Join%20group-EB1923?style=flat-square" alt="Join the QQ group"></a>
  <a href="https://discord.gg/rXCSNSc"><img src="https://img.shields.io/badge/Discord-Join%20server-5865F2?style=flat-square" alt="Join the Discord server"></a>
</p>
<p align="center">
  <a href="https://dev.ultikits.com/guide/introduction">Docs</a> · <a href="README.zh-CN.md">简体中文</a> · <a href="#quick-start">Quick start</a> ·
  <a href="https://doc.ultikits.com/en/module/">Modules</a> ·
  <a href="https://github.com/UltiKits/UltiTools-Reborn/releases/tag/v7.16.0">Download</a>
</p>
<!-- markdownlint-enable MD033 -->

## Why UltiTools?

Declare commands, data, and services instead of wiring them by hand.

| You want to… | Plain Paper | With UltiTools | Module | Plugin |
| --- | --- | --- | :---: | :---: |
| Add a command | Build a Brigadier tree and wire checks | [`@CmdMapping`](https://dev.ultikits.com/guide/essentials/cmd-executor) methods become typed subcommands | ✓ | ✓¹ |
| Store data | Write JDBC or file I/O | One [`@Table` model](https://dev.ultikits.com/guide/essentials/data-storage) and fluent query API for MySQL, SQLite, and JSON² | ✓ | ✓ |
| Commit writes together | Manage commits and rollbacks | [`@Transactional`](https://dev.ultikits.com/guide/advanced/transactions) on all three backends³ | ✓ | ✓ |
| Load typed settings | Read YAML keys and validate values | [`@ConfigEntry` fields](https://dev.ultikits.com/guide/advanced/config-validation) generate commented YAML and validate settings⁴ | ✓ | ✓ |
| Catch declaration mistakes at startup | Write startup checks | Report [invalid command mappings](https://dev.ultikits.com/guide/essentials/cmd-executor#rejected-formats), settings, or module API levels at load time | ✓ | ◐⁵ |
| Wire services and listeners | Pass services by hand; register commands and listeners | Scan commands and `@EventListener` beans, inject with [`@Autowired`][ioc], and clean up on unload or disconnect | ✓ | ◐⁶ |
| Schedule work | Call the Paper scheduler | [`@Scheduled`](https://dev.ultikits.com/guide/advanced/scheduled-tasks) methods with optional config-bound timing | ✓ | ✓⁷ |
| Localize messages | Set up Adventure translations and fallback | [`Messages`](https://dev.ultikits.com/guide/essentials/messages) for MiniMessage catalogs, fallback, and operator overrides | ✓ | ✓⁸ |
| Show values on scoreboards and in chat formats | Write a PlaceholderAPI expansion | [`@Placeholder`](https://dev.ultikits.com/guide/advanced/placeholders) methods provide PlaceholderAPI placeholders without a dependency on that plugin | ✓ | ✓ |
| Let players switch features on and off | Store every choice and build a settings menu | [`PlayerToggles`](https://dev.ultikits.com/guide/advanced/player-toggles) store the choices and show all switches on one `/settings` page | ✓ | ✓ |
| Build a full page from components | Arrange dialog controls by hand | [`Layout`](compatibility/7.15.md#user-interfaces-and-messages-715) (Experimental) uses optional resource packs and falls back to a plain dialog without the panel pack | ✓ | ✓ |
| Keep sensitive fields blank on redraw | Clear previous input on every retry | [`TextInput.Builder.sensitive()`](compatibility/7.16.md#forms-and-confirmations-716) (Experimental) omits previous input on redraw but leaves typing visible | ✓ | ✓ |
| Show confirmations and notices | Build a panel for each message | [`Confirm` and `Notice`](compatibility/7.16.md#panel-appearance-716) use the panel pack when available and page long messages | ✓ | ✓ |
| Show full-size item icons | Supply custom artwork | [`Node.icon16`](compatibility/7.16.md#icons-and-resource-packs-716) (Experimental) displays item icons in 16 px panel slots | ✓ | ✓ |
| Page long text | Estimate line breaks by hand | [`PagedBody`](compatibility/7.16.md#pages-and-actions-716) (Experimental) measures a page and returns the next text offset | ✓ | ✓ |
| Keep a player's inventory safe during a game | Save, clear and restore it by hand | [`PlayerHolds`](https://dev.ultikits.com/guide/advanced/player-holds) keep inventory and experience and give them back, also after a crash | ✓ | ✓ |
| Keep copies of stored data | Write backup code | [Data snapshots](https://dev.ultikits.com/guide/essentials/data-storage#data-snapshots) of SQLite and JSON data, daily and before an update, without code of your own | ✓ | ✓ |

[ioc]: https://dev.ultikits.com/guide/advanced/ioc-container

**Module**: a JAR loaded by UltiTools. **Plugin**: your own Paper plugin with `depend: [UltiTools]` that calls `UltiToolsAPI.connect(this)`. ✓ supported · ◐ partly supported (see note) · — not available.

¹ Both support permissions, sender restrictions, cooldowns, and completion. Connected plugins can [bind `@CmdCD`](compatibility/7.2.md#configuration-ownership) to their own registered settings.
Command executors with `manualRegister = true` are unavailable to external plugins. New roots or changed trees connected after startup need `/minecraft:reload` or a restart.

² The operator selects the backend server-wide; switching does not migrate data, and authors must avoid MySQL table-name collisions.

Experimental `@Index` declarations on a `@Table` class create missing indexes in SQLite and MySQL on first use, blocking the calling thread. JSON ignores them.

As of 7.10.0, experimental `@Unique` declarations allow one row per combination of columns on all three backends. If stored rows already break the rule, the module does not load, or the connection fails, and the error lists those rows. No data is changed.

If SQLite startup reports that another row holds a legacy row’s derived ID, the legacy row has no stored ID. For an entity loaded from that row, `update(entity)`, `updateIf` and `updateAll` throw `DataAccessException` without changing any rows. The same applies to query builder deletion matching that row. Passing the derived ID to `update(column, value, id)` or `delById(id)` targets the row that holds it. So does calling `update(entity)` on a new instance whose `getId()` returns that ID.
Before cleanup, back up the database and check the backup for a condition that matches only the intended row. Use that condition directly with `del(WhereCondition...)` to remove the row.

³ Only operations joining the same module’s or plugin’s transaction on the same thread commit or roll back together; messages and other side effects are excluded, and concurrent read-modify-write still needs conditional updates or locks.

⁴ Connected plugins discover top-level `@ConfigEntity` classes under their main class’s package in their own JAR or class directory.
Components can inject those settings, and files live in the plugin’s data folder. See [configuration ownership](compatibility/7.2.md#configuration-ownership).
If settings fail constraint validation, the module cannot load or the plugin cannot connect. UltiTools reports the reasons for each affected field. UltiTools fills missing keys only when safe.

⁵ At `connect`, invalid typed settings or configuration bindings (see ¹, ⁴ and ⁷), duplicate command paths or unknown completion providers stop the connection. External plugins have no module API level to check. Root command label conflicts are logged and reject that command, but the connection still succeeds.

⁶ Plugins scan only the main class’s package and subpackages and keep the `JavaPlugin` lifecycle instead of module hooks.

⁷ Modules and connected plugins can set literal delays and periods or use `delayKey` and `periodKey` to bind them to their own registered settings. The framework validates those bindings.
On a full `/ul reload`, valid timing changes reschedule bound tasks that still have work to run, and valid cooldown changes apply to new command invocations. A one-shot task that has already run stays finished. See [reload behavior](compatibility/7.2.md#external-plugin-reloads).

⁸ With `language: auto`, messages follow the player’s client locale. External plugins need a bundled catalog.
A full `/ul reload` refreshes a connected plugin’s overrides after its configuration reloads successfully. If a configuration fails validation, it keeps its previous values and any configurations already reloaded keep their new values. The plugin skips its message refresh for that run.
Call `UltiToolsAPI.reloadMessages(this)` to refresh just the messages.

**[Write a module](#write-an-ultitools-module)** · **[Use it from your own plugin](#already-have-a-paper-plugin)**

<details><summary>Compare: transfer a balance in one transaction</summary>

Both examples debit one account and credit another with the same amount. They assume the two accounts exist and are distinct, the inputs are validated, and nothing else writes to those accounts at the same time.
Both omit setup and calling code: the Paper plugin provides a JDBC data source and an existing table;
the UltiTools module provides a registered `AccountEntity` and calls the injected service. The examples show only the transaction boundary; they are not a complete payment system.

<table><tr><th>Plain JDBC — 29 non-blank Java lines</th><th>UltiTools module — 19 non-blank Java lines</th></tr>
<tr><td valign="top">

```java
import java.sql.SQLException;
import javax.sql.DataSource;

class JdbcTransfer {
    static void transfer(DataSource source, String from, String to, double amount)
            throws SQLException {
        try (var db = source.getConnection()) {
            db.setAutoCommit(false);
            try {
                try (var sql = db.prepareStatement(
                        "UPDATE account_data SET balance = balance + ? WHERE player_id = ?")) {
                    sql.setDouble(1, -amount);
                    sql.setString(2, from);
                    sql.executeUpdate();
                    sql.setDouble(1, amount);
                    sql.setString(2, to);
                    sql.executeUpdate();
                }
                db.commit();
            } catch (SQLException | RuntimeException failure) {
                try {
                    db.rollback();
                } catch (SQLException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                }
                throw failure;
            }
        }
    }
}
```

</td><td valign="top">

```java
package com.ultikits.docs.transactions;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.annotations.Transactional;

@Service
public class AccountService {
    @Autowired private UltiToolsPlugin plugin;

    @Transactional(rollbackFor = IllegalAccessException.class)
    public void transfer(String from, String to, double amount) throws IllegalAccessException {
        var accounts = plugin.getDataOperator(AccountEntity.class);
        var debit = accounts.query().where("player_id").eq(from).first();
        var credit = accounts.query().where("player_id").eq(to).first();
        debit.setBalance(debit.getBalance() - amount);
        credit.setBalance(credit.getBalance() + amount);
        accounts.update(debit);
        accounts.update(credit);
    }
}
```

</td></tr></table></details>

## Quick start

Both paths target **UltiTools-API 7.16.0 on Paper 26.3 build 258 with Java 25**. Build with JDK 25, targeting Java 25.

### Add the dependencies

Add these entries to your `pom.xml`. The server supplies both dependencies, so use `provided` and do not bundle them in your JAR.

```xml
<repositories>
    <repository>
        <id>papermc</id>
        <url>https://repo.papermc.io/repository/maven-public/</url>
    </repository>
</repositories>
<dependencies>
    <dependency>
        <groupId>com.ultikits</groupId><artifactId>UltiTools-API</artifactId>
        <version>7.16.0</version><scope>provided</scope>
    </dependency>
    <dependency>
        <groupId>io.papermc.paper</groupId><artifactId>paper-api</artifactId>
        <version>26.3.build.258-stable</version><scope>provided</scope>
    </dependency>
</dependencies>
```

Use Maven Compiler Plugin 3.6 or later and set `<maven.compiler.release>25</maven.compiler.release>` in your POM's `<properties>`.

If your Gradle build applies the `java` plugin, use `compileOnly` with the same two dependencies:

```groovy
repositories {
    mavenCentral()
    maven { url = uri('https://repo.papermc.io/repository/maven-public/') }
}
dependencies {
    compileOnly 'com.ultikits:UltiTools-API:7.16.0'
    compileOnly 'io.papermc.paper:paper-api:26.3.build.258-stable'
}
java { toolchain { languageVersion = JavaLanguageVersion.of(25) } }
```

### Write an UltiTools module

Save this class as `src/main/java/com/example/hello/HelloModule.java`. `@UltiToolsModule` scans the
module class's own package by default, so the annotation needs no attributes. Since UltiTools-API 7.3.0,
the `registerSelf()` override is optional: the inherited implementation returns `true`, so
keep the override only when the module needs startup work or must refuse startup. Dropping the
override, or using any 7.3 API, requires declaring `api-version: 730` in `plugin.yml`: a 7.0-7.2
server then refuses the module up front instead of failing at runtime.

```java
package com.example.hello;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;

@UltiToolsModule
public class HelloModule extends UltiToolsPlugin {
    // optional on UltiTools-API 7.3.0+ (required when declaring api-version below 730)
    @Override
    public boolean registerSelf() {
        return true;
    }
}
```

Create `src/main/resources/plugin.yml` so it ends up at the root of the module JAR:

```yaml
name: HelloModule
version: '1.0.0'
main: com.example.hello.HelloModule
api-version: 700
```

`700` is the integer **UltiTools module API level**, not Paper's `api-version`. An UltiTools module extends `UltiToolsPlugin`, not `JavaPlugin`.
Set it to the level of the oldest UltiTools release your module supports. Before 7.10.0 the level is the version without its dots: 7.9.0 is `790`. From 7.10.0 on it is major × 10000 + minor × 100 + patch: 7.10.0 is `71000` and 8.0.0 is `80000`.

1. Run `mvn clean package` in your module project and take its JAR from `target/`.
2. With the server stopped and [UltiTools installed](#for-server-operators), put the module JAR in `plugins/UltiTools/plugins/`. Create the directory if it does not exist yet.
3. Start the server and run `ul list` from the server console. `HelloModule` should appear in the list.

This example is adapted from the [developer quick start](https://dev.ultikits.com/guide/quick-start), which also walks through project setup.

### Already have a Paper plugin?

Keep your `JavaPlugin` and install its JAR in `plugins/`, not the modules directory. Make these three changes:

1. Add `depend: [UltiTools]` to `plugin.yml`, or add `UltiTools: {load: BEFORE, required: true, join-classpath: true}` under `dependencies.server` in `paper-plugin.yml`.
2. Call `UltiToolsAPI.connect(this);` in `onEnable()`.
3. Call `UltiToolsAPI.disconnect(this);` in `onDisable()`.

Build the [standalone external plugin example](examples/external-plugin/) to see how to test this setup with `@UltiToolsTest`.
See the [External Plugin API guide](https://dev.ultikits.com/guide/advanced/external-plugin-api) for a fuller example and features available only to modules.
It also shows [both descriptor forms](https://dev.ultikits.com/guide/advanced/external-plugin-api#_2-dependencies-in-plugin-descriptors)
and [where your data and configuration files live](https://dev.ultikits.com/guide/advanced/external-plugin-api#data-and-configuration-locations):
in your plugin's own folder, `plugins/<plugin name>/`, never in UltiTools' module directories.

## Developer tooling

UltiTools-API 7.16.0 offers these tools to both module authors and external plugin developers.
Before running `docs` or `check-migration`, set your project's `UltiTools-API` dependency to 7.1.0 or later. Both goals read that JAR.
Earlier JARs, including 7.0.0, contain neither the framework reference nor the migration rules: `docs` extracts no framework reference, and `check-migration` succeeds without checking any source files.

- **[Test kit](https://dev.ultikits.com/guide/advanced/testing)** (experimental): use `com.ultikits:ultitools-testkit:7.16.0` with `@UltiToolsTest` for startup and command tests in-process.
  Only module tests can replace beans, override startup configuration, or inject beans into test fields.
  To test your packaged JAR on Paper, run `@UltiToolsServerTest` as a Failsafe `*IT` with `mvn verify`; it is skipped unless you accept the Mojang EULA by setting `ULTITOOLS_ACCEPT_MOJANG_EULA=true`.
  In such a test, [`RealServer`](https://dev.ultikits.com/guide/advanced/testing#restart-the-server) can stop, kill and start the server again to show what a restart or a crash does to your data.
- **[Offline documentation](src/main/agent-docs/README.md):** run `mvn com.ultikits:ultitools-maven-plugin:2.1.0:docs` in your project to extract the framework JAR’s reference to `target/ultitools-docs/`.
- **Migration check ([Maven plugin](https://dev.ultikits.com/guide/advanced/maven-plugin)):** run `mvn com.ultikits:ultitools-maven-plugin:2.1.0:check-migration`
  to check class and annotation references in main and test Java sources against the framework JAR’s copy of [`compatibility/migrations.json`](compatibility/migrations.json).
  If you bind the goal in your POM, pass `-Dultitools.migration.skip=true` to skip it for one build.
- **[Error codes](https://dev.ultikits.com/guide/reference/errors):** for a framework message such as `[ULTI-3006]`, open `target/ultitools-docs/errors/ULTI-3006.md` after running `docs` to find the cause and fix.

## For server operators

1. Run **Paper 26.3 build 258 with Java 25**.
2. Download `UltiTools-API-7.16.0.jar` from the [7.16.0 GitHub release](https://github.com/UltiKits/UltiTools-Reborn/releases/tag/v7.16.0), put it in the server's `plugins/` directory, and start the server.
   The first start needs network access unless the runtime libraries are already cached.
3. Check the module JAR’s `plugin.yml`: UltiTools 7.16.0 accepts an integer `api-version` from 700 through 71600. A 7.0 module declaring 700 does not need a new release just to meet this requirement.
   Stop the server, place the JAR under `plugins/UltiTools/plugins/`, remove any older copy, and start the server.

Use a full restart after changing JARs. `/ul reload` reloads configuration and message overrides for the framework, modules, and connected external plugins.

Use [`/upm` module management](https://dev.ultikits.com/guide/advanced/module-versioning#updating-and-uninstalling-on-a-server) to queue installs, updates, or removals for the next restart; if an install or
update fails to load, UltiTools rolls it back. For optional remote operations, see [panel integration and its capability settings](https://dev.ultikits.com/guide/advanced/panel-integration).
Edit UltiTools' own `plugins/UltiTools/config.yml` on the server: the panel can read this file but never write or delete it.

Browse [modules built with UltiTools](https://doc.ultikits.com/en/module/) and check the author’s release notes for any additional requirements.

## Explore the API

- [Configuration](https://dev.ultikits.com/guide/essentials/config-file) · [Messages](https://dev.ultikits.com/guide/essentials/messages)
- [Scheduling](https://dev.ultikits.com/guide/advanced/scheduled-tasks) · [Module EventBus](https://dev.ultikits.com/guide/advanced/module-eventbus)
- [Declarative GUI](https://dev.ultikits.com/guide/advanced/declarative-gui) (experimental) · [7.16.0 Javadoc](https://dev.ultikits.com/api/7.16.0/index.html)

## Compatibility and upgrades

Use UltiTools 7.16.0 for **Paper 26.3 build 258 with Java 25**; this is an exact target, not a minimum version, and plain Spigot is not supported.
If you need to load new module JARs without restarting the server, this release is not a fit.

The [public API policy](COMPATIBILITY.md#what-the-version-number-means) gives a named deprecation warning at least one minor version before removal.

Migrating a module from 6.x? Follow [Upgrading from 6.x to 7.0](https://dev.ultikits.com/guide/advanced/upgrading-to-7) and rebuild against the new API. Changing the descriptor alone does not make a 6.x JAR compatible. For an external plugin, follow the [standalone Paper plugin migration steps](https://dev.ultikits.com/guide/advanced/upgrading-to-7#external-paper-plugins).

See the [support matrix](COMPATIBILITY.md#support-matrix), [startup limitations](compatibility/7.0.md#two-stage-paper-startup-and-known-limitations-as-of-700), and [7.16.0 release notes](https://dev.ultikits.com/guide/release-notes/7.16.0).

## Community

Ask questions in the [QQ group](https://qm.qq.com/q/i5GeDH6a7C) or on [Discord](https://discord.gg/rXCSNSc), and report reproducible bugs in [GitHub Issues](https://github.com/UltiKits/UltiTools-Reborn/issues).

## Contributing

Read the [contribution guide](CONTRIBUTING.md). To report a security issue, follow the [security policy](SECURITY.md).

Include the framework version, Paper build and Java version in bug reports.

To build the released framework from source, check out the `v7.16.0` tag and run `mvn clean package` with JDK 25. The framework JAR is `target/UltiTools-API-7.16.0.jar`.

## License

UltiTools-API is distributed under the [MIT License](LICENSE).
