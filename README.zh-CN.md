<!-- markdownlint-configure-file {"MD013":{"line_length":240,"code_blocks":false,"tables":false},"MD033":{"allowed_elements":["details","summary","table","tr","th","td"]}} -->
<!-- markdownlint-disable MD033 -->
<!-- markdownlint-disable-next-line MD041 -->
<p align="center"><img src="https://github.com/UltiKits/UltiTools-Reborn/assets/62180110/f5e8e7d3-e97d-4d37-a9ab-ba3722dc6faa" width="120" height="120" alt="UltiTools 标志"></p>
<h1 align="center">UltiTools-API</h1>
<p align="center">UltiTools-API 是一个 Paper 插件框架：可以把功能写成由 UltiTools 加载的模块，也可以让现有的 Paper 插件接入，使用它的命令、依赖注入、数据存储和消息。<br>
<a href="#编写-ultitools-模块">编写模块</a> · <a href="#已有-paper-插件">在自己的插件中使用</a></p>
<p align="center">
  <a href="https://central.sonatype.com/artifact/com.ultikits/UltiTools-API/7.16.0"><img src="https://img.shields.io/badge/Maven_Central-7.16.0-blue?style=flat-square" alt="Maven Central: 7.16.0"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-green?style=flat-square" alt="MIT 许可证"></a>
  <img src="https://img.shields.io/badge/Paper-26.3-blue?style=flat-square" alt="Paper 26.3">
  <img src="https://img.shields.io/badge/Java-25-orange?style=flat-square" alt="Java 25">
  <a href="https://deepwiki.com/UltiKits/UltiTools-Reborn"><img src="https://deepwiki.com/badge.svg" alt="Ask DeepWiki"></a>
</p>
<p align="center">
  <a href="https://qm.qq.com/q/i5GeDH6a7C"><img src="https://img.shields.io/badge/QQ-Join%20group-EB1923?style=flat-square" alt="加入 QQ 群"></a>
  <a href="https://discord.gg/rXCSNSc"><img src="https://img.shields.io/badge/Discord-Join%20server-5865F2?style=flat-square" alt="加入 Discord 服务器"></a>
</p>
<p align="center">
  <a href="https://dev.ultikits.com/zh/guide/introduction">开发文档</a> · <a href="README.md">English</a> · <a href="#快速开始">快速开始</a> ·
  <a href="https://doc.ultikits.com/module/">模块列表</a> ·
  <a href="https://github.com/UltiKits/UltiTools-Reborn/releases/tag/v7.16.0">下载</a>
</p>
<!-- markdownlint-enable MD033 -->

## 为什么选择 UltiTools？

直接声明命令、数据和服务，把注册和装配交给框架。

| 你想做什么 | 原生 Paper | 使用 UltiTools | 模块 | 外部插件 |
| --- | --- | --- | :---: | :---: |
| 添加命令 | 手写 Brigadier 命令树并接入校验 | 用 [`@CmdMapping`](https://dev.ultikits.com/zh/guide/essentials/cmd-executor) 方法声明带类型参数的子命令 | ✓ | ✓¹ |
| 存储数据 | 编写 JDBC 或文件读写代码 | MySQL、SQLite 和 JSON 共用一套 [`@Table` 实体](https://dev.ultikits.com/zh/guide/essentials/data-storage)与链式查询 API² | ✓ | ✓ |
| 将多次写入一起提交 | 手动提交和回滚 | 三种后端都支持 [`@Transactional`](https://dev.ultikits.com/zh/guide/advanced/transactions)³ | ✓ | ✓ |
| 加载类型化配置 | 读取 YAML 键并校验值 | 用 [`@ConfigEntry` 字段](https://dev.ultikits.com/zh/guide/advanced/config-validation)生成带注释的 YAML 并校验配置⁴ | ✓ | ✓ |
| 启动时发现声明错误 | 自己编写启动检查 | 加载时报告[命令映射](https://dev.ultikits.com/zh/guide/essentials/cmd-executor#被拒绝的格式)、配置或模块 API 级别错误 | ✓ | ◐⁵ |
| 装配服务和监听器 | 手动创建并传递服务，再逐个注册命令和监听器 | 扫描命令和 `@EventListener` 组件，用 [`@Autowired`](https://dev.ultikits.com/zh/guide/advanced/ioc-container) 注入服务，卸载或断开时清理 | ✓ | ◐⁶ |
| 调度任务 | 调用 Paper 调度器 | 用 [`@Scheduled`](https://dev.ultikits.com/zh/guide/advanced/scheduled-tasks) 标注方法，可将调度时间绑定到配置 | ✓ | ✓⁷ |
| 本地化消息 | 设置 Adventure 翻译和回退规则 | [`Messages`](https://dev.ultikits.com/zh/guide/essentials/messages) 提供 MiniMessage 消息目录、回退和服主覆盖 | ✓ | ✓⁸ |
| 在计分板和聊天格式里显示数值 | 自己编写 PlaceholderAPI 扩展 | 用 [`@Placeholder`](https://dev.ultikits.com/zh/guide/advanced/placeholders) 标注方法即可提供 PlaceholderAPI 占位符，无须依赖该插件 | ✓ | ✓ |
| 让玩家自己开关功能 | 保存每个玩家的选择并制作设置菜单 | [`PlayerToggles`](https://dev.ultikits.com/zh/guide/advanced/player-toggles) 保存选择，并在 `/settings` 一个页面上列出所有开关 | ✓ | ✓ |
| 用组件搭建整页界面 | 手动排列对话框控件 | [`Layout`](compatibility/7.15.md#user-interfaces-and-messages-715)（实验性）支持可选资源包，未加载面板包时显示普通对话框 | ✓ | ✓ |
| 重绘时清空敏感字段 | 每次重试都手动清空 | [`TextInput.Builder.sensitive()`](compatibility/7.16.md#forms-and-confirmations-716)（实验性）重绘时不回填，输入时文字仍可见 | ✓ | ✓ |
| 显示确认和通知 | 为每条消息搭建面板 | [`Confirm` 和 `Notice`](compatibility/7.16.md#panel-appearance-716)在面板包可用时使用面板，长消息自动分页 | ✓ | ✓ |
| 显示完整尺寸的物品图标 | 自备图案 | [`Node.icon16`](compatibility/7.16.md#icons-and-resource-packs-716)（实验性）在面板的 16 像素图标位显示物品图标 | ✓ | ✓ |
| 为长正文分页 | 手动估算换行位置 | [`PagedBody`](compatibility/7.16.md#pages-and-actions-716)（实验性）测量一页能容纳的文字并返回下一页的起始位置 | ✓ | ✓ |
| 游戏期间保管玩家背包 | 手动保存、清空和恢复 | [`PlayerHolds`](https://dev.ultikits.com/zh/guide/advanced/player-holds) 保管背包和经验并原样归还，服务器崩溃后也能归还 | ✓ | ✓ |
| 为已存储的数据保留副本 | 自己编写备份代码 | SQLite 和 JSON 数据的[数据快照](https://dev.ultikits.com/zh/guide/essentials/data-storage#data-snapshots)，每天一次、更新前一次，无须编写代码 | ✓ | ✓ |

**模块**：由 UltiTools 加载的 JAR。**外部插件**：声明 `depend: [UltiTools]` 并调用 `UltiToolsAPI.connect(this)` 的自有 Paper 插件。✓ 支持 · ◐ 部分支持（见注释） · — 不可用。

¹ 两者都能声明权限、发送者限制、冷却和补全。已接入的外部插件可以[将 `@CmdCD` 绑定到自己的已注册配置](compatibility/7.2.md#configuration-ownership)。
外部插件无法使用 `manualRegister` 执行器。启动后接入的新根命令或有变更的命令树需要执行 `/minecraft:reload` 或重启服务器。

² 存储后端由服主统一选择；切换后端不会迁移数据，使用 MySQL 时作者须避免表名冲突。

在 `@Table` 类上声明实验性注解 `@Index` 后，SQLite 和 MySQL 会在首次使用时创建缺失的索引，期间会阻塞调用线程。JSON 会忽略该注解。

自 7.10.0 起，实验性注解 `@Unique` 在三种存储后端上都保证所列各列的每种取值组合只有一行。如果已有的行违反这条规则，模块不会加载，外部插件则接入失败，报错会列出这些行。框架不会改动任何数据。

如果 SQLite 启动时报告旧数据行推导出的 ID 已被另一行占用，则该旧数据行没有已存储的 ID。
对从该旧数据行读出的实体调用 `update(entity)`、`updateIf` 或 `updateAll`，会抛出 `DataAccessException`，不改变任何行。通过查询构建器删除时，匹配到该行也会抛出同样的异常，不删除任何行。
将推导出的 ID 传给 `update(column, value, id)` 或 `delById(id)` 时，操作针对实际持有该 ID 的行。如果新建实体的 `getId()` 返回该 ID，调用 `update(entity)` 也会更新持有该 ID 的行。
清理前请备份数据库，并在备份中确认筛选条件只匹配要清理的行。删除时，将该条件直接传给 `del(WhereCondition...)`。

³ 只有同一线程上加入同一模块或插件事务的操作才会一起提交或回滚；发送消息等副作用不在事务内，并发读改写仍需条件更新或加锁。

⁴ 外部插件接入时，只会在自己的 JAR 或类目录中查找主类所在包及其子包下的顶层 `@ConfigEntity` 类。
组件可以注入这些配置，文件保存在插件的数据目录中。参见[配置归属](compatibility/7.2.md#configuration-ownership)。
配置未通过约束校验时，模块无法加载或插件无法接入。UltiTools 会报告各个相关字段的原因。UltiTools 只在安全时补齐缺失的键。

⁵ 调用 `connect` 时，类型化配置或配置绑定未通过校验（见 ¹、⁴、⁷）、命令路径重复或补全提供者不存在，都会导致接入失败。外部插件无须声明模块 API 级别，因此不检查这一项。根命令标签冲突时，该命令被拒绝并记日志，接入本身仍成功。

⁶ 外部插件只扫描主类所在包及其子包，沿用 `JavaPlugin` 生命周期，不使用模块钩子。

⁷ 模块和已接入的外部插件都可以直接设置延时和周期，也可以通过 `delayKey` 和 `periodKey` 将它们绑定到自己的已注册配置。框架会校验这些绑定。
执行完整的 `/ul reload` 时，有效的调度时间变更会重新调度仍有待执行的绑定任务，有效的冷却变更会应用到新的命令调用。已执行完毕的一次性任务不会再次启动。参见[重载行为](compatibility/7.2.md#external-plugin-reloads)。

⁸ `language: auto` 时按玩家客户端语言显示。外部插件须随 JAR 提供消息目录。
执行完整的 `/ul reload` 时，已接入的外部插件在配置成功重载后会刷新消息覆盖内容。如果某份配置校验失败，该配置会保留原值，已成功重载的配置仍使用新值。插件会在本次重载中跳过消息刷新。
如需只刷新消息，可调用 `UltiToolsAPI.reloadMessages(this)`。

**[编写模块](#编写-ultitools-模块)** · **[在自己的插件中使用](#已有-paper-插件)**

<details><summary>对照：在一次事务中转账</summary>

两段示例都从一个账户扣减余额，并给另一个账户增加相同的余额；假定两个账户已存在且互不相同，输入已经校验，且没有并发写入这些账户。两边都省略初始化和调用代码：Paper 插件提供 JDBC 数据源和现有数据表；UltiTools 模块提供已注册的 `AccountEntity`，并调用注入的服务。这些示例只展示事务边界，不是完整的支付系统。

<table><tr><th>纯 JDBC：29 行非空 Java 代码</th><th>UltiTools 模块：19 行非空 Java 代码</th></tr>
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

## 快速开始

两种接入方式都面向 **UltiTools-API 7.16.0、Paper 26.3 build 258 和 Java 25**。使用 JDK 25 构建，并将编译目标设为 Java 25。

### 添加依赖

将这些条目添加到 `pom.xml`。服务器会提供这两个依赖，所以都使用 `provided` 作用域，不要将它们打包进 JAR。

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

使用 Maven Compiler Plugin 3.6 或更高版本，并在 POM 的 `<properties>` 中设置 `<maven.compiler.release>25</maven.compiler.release>`。

如果 Gradle 项目已应用 `java` 插件，请用 `compileOnly` 声明相同的两个依赖：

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

### 编写 UltiTools 模块

将此类保存为 `src/main/java/com/example/hello/HelloModule.java`。`@UltiToolsModule` 默认扫描
模块类所在的包，因此注解无需参数。UltiTools-API 7.3.0 起，`registerSelf()` 覆盖是可选的：
继承的默认实现返回 `true`，仅在模块需要启动逻辑或必须拒绝启动时才保留它。去掉该覆盖或使用任何
7.3 API，都必须在 `plugin.yml` 中声明 `api-version: 730`：这样 7.0-7.2 服务器会在加载时直接拒绝该
模块，而不是在运行时才失败。

```java
package com.example.hello;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;

@UltiToolsModule
public class HelloModule extends UltiToolsPlugin {
    // 7.3.0+ 起可选（声明低于 730 的 api-version 时必需）
    @Override
    public boolean registerSelf() {
        return true;
    }
}
```

创建 `src/main/resources/plugin.yml`，使它打包到模块 JAR 的根目录：

```yaml
name: HelloModule
version: '1.0.0'
main: com.example.hello.HelloModule
api-version: 700
```

`700` 是整数形式的 **UltiTools 模块 API 级别**，不是 Paper 的 `api-version`。UltiTools 模块继承 `UltiToolsPlugin`，而非 `JavaPlugin`。
请填写模块支持的最旧 UltiTools 版本所对应的级别。7.10.0 之前，级别是去掉点的版本号：7.9.0 对应 `790`。从 7.10.0 起，级别是主版本 × 10000 + 次版本 × 100 + 补丁版本：7.10.0 对应 `71000`，8.0.0 对应 `80000`。

1. 在模块项目中运行 `mvn clean package`，从 `target/` 取得 JAR。
2. [安装 UltiTools](#服务器运维) 后，在服务器停止时将模块 JAR 放入 `plugins/UltiTools/plugins/`。如果目录不存在，请先创建。
3. 启动服务器，在控制台运行 `ul list`。列表中应出现 `HelloModule`。

此示例改编自[开发文档的快速开始](https://dev.ultikits.com/zh/guide/quick-start)，其中也有完整的项目搭建步骤。

### 已有 Paper 插件？

保留 `JavaPlugin`，将插件 JAR 放在 `plugins/`，而非模块目录。添加以下三处：

1. 在 `plugin.yml` 中声明 `depend: [UltiTools]`，或在 `paper-plugin.yml` 的 `dependencies.server` 下添加 `UltiTools: {load: BEFORE, required: true, join-classpath: true}`。
2. 在 `onEnable()` 中调用 `UltiToolsAPI.connect(this);`。
3. 在 `onDisable()` 中调用 `UltiToolsAPI.disconnect(this);`。

完整示例及模块专属功能见[外部插件 API 指南](https://dev.ultikits.com/zh/guide/advanced/external-plugin-api)。
指南中还给出了[两种描述文件的依赖写法](https://dev.ultikits.com/zh/guide/advanced/external-plugin-api#_2-插件描述文件中的依赖)，
并说明了[数据与配置文件的位置](https://dev.ultikits.com/zh/guide/advanced/external-plugin-api#数据与配置文件位置)：
它们都在插件自己的目录 `plugins/<插件名>/` 下，不会放进 UltiTools 的模块目录。

构建[独立外部插件示例](examples/external-plugin/)，了解如何用 `@UltiToolsTest` 测试这种接入方式。

## 开发工具

UltiTools-API 7.16.0 为模块作者和外部插件开发者提供以下工具。
运行 `docs` 或 `check-migration` 前，请先把项目的 `UltiTools-API` 依赖设为 7.1.0 或更高版本。两个目标都读取这个依赖的 JAR。
7.0.0 及更早版本的 JAR 既不含框架参考文档，也不含迁移规则：`docs` 不会提取框架参考文档，`check-migration` 会直接通过，不检查任何源码。

- **[测试包](https://dev.ultikits.com/zh/guide/advanced/testing)**（实验性）：使用 `com.ultikits:ultitools-testkit:7.16.0` 的 `@UltiToolsTest` 在进程内测试启动和命令。
  只有模块测试支持替换 Bean、覆盖启动配置或向测试类字段注入 Bean。
  要在 Paper 上测试打包后的 JAR，请将 `@UltiToolsServerTest` 测试类命名为 `*IT`，用 `mvn verify` 交给 Failsafe 运行；除非你接受 Mojang EULA 并设置 `ULTITOOLS_ACCEPT_MOJANG_EULA=true`，否则测试会跳过。
  在这类测试中，[`RealServer`](https://dev.ultikits.com/zh/guide/advanced/testing#restart-the-server) 可以停止、强制结束并重新启动服务器，检查重启或崩溃对数据的影响。
- **[离线文档](src/main/agent-docs/README.md)**：在项目中运行 `mvn com.ultikits:ultitools-maven-plugin:2.1.0:docs`，将框架 JAR 中的参考文档提取到 `target/ultitools-docs/`。
- **迁移检查（[Maven 插件](https://dev.ultikits.com/zh/guide/advanced/maven-plugin)）**：运行 `mvn com.ultikits:ultitools-maven-plugin:2.1.0:check-migration`，
  按框架 JAR 中随附的 [`compatibility/migrations.json`](compatibility/migrations.json) 规则表检查 Java 主源码和测试源码中的类与注解引用。
  如果已在 POM 中绑定此目标，可传入 `-Dultitools.migration.skip=true` 跳过本次构建的检查。
- **[错误码](https://dev.ultikits.com/zh/guide/reference/errors)**：如果框架消息带有 `[ULTI-3006]` 这样的错误码，运行 `docs` 后打开 `target/ultitools-docs/errors/ULTI-3006.md` 即可查看原因和修复方法。

## 服务器运维

1. 运行 **Paper 26.3 build 258 和 Java 25**。
2. 从 [GitHub 上的 7.16.0 发布页](https://github.com/UltiKits/UltiTools-Reborn/releases/tag/v7.16.0)下载 `UltiTools-API-7.16.0.jar`，放入服务器的 `plugins/` 目录，然后启动服务器。
   除非运行时依赖库已缓存，否则首次启动需要联网。
3. 查看模块 JAR 中的 `plugin.yml`：UltiTools 7.16.0 接受 700 至 71600（含两端）的整数 `api-version`。面向 7.0 构建且声明为 700 的模块已经满足这项要求，无须专门发布新版。
   停止服务器，将 JAR 放入 `plugins/UltiTools/plugins/`，移除旧版文件，再启动服务器。

更换 JAR 后请完整重启。`/ul reload` 会重载框架、模块和已接入外部插件的配置及消息覆盖。

用 [`/upm` 管理模块](https://dev.ultikits.com/zh/guide/advanced/module-versioning#%E5%9C%A8%E6%9C%8D%E5%8A%A1%E5%99%A8%E4%B8%8A%E6%9B%B4%E6%96%B0%E5%92%8C%E5%8D%B8%E8%BD%BD)，将安装、更新或卸载排队到下次重启；安装或更新后的模块未能加载时，UltiTools 会回滚这次变更。
若需要远程操作，请查阅[面板集成及其能力设置](https://dev.ultikits.com/zh/guide/advanced/panel-integration)。
UltiTools 自己的 `plugins/UltiTools/config.yml` 要在服务器上本地编辑：面板可以读取这个文件，但不能写入或删除。

浏览[使用 UltiTools 开发的模块列表](https://doc.ultikits.com/module/)，并查看模块作者的发布说明，确认是否有其他要求。

## 探索 API

- [配置文件](https://dev.ultikits.com/zh/guide/essentials/config-file) · [消息与语言](https://dev.ultikits.com/zh/guide/essentials/messages)
- [定时任务](https://dev.ultikits.com/zh/guide/advanced/scheduled-tasks) · [模块事件总线](https://dev.ultikits.com/zh/guide/advanced/module-eventbus)
- [声明式 GUI](https://dev.ultikits.com/zh/guide/advanced/declarative-gui)（实验性） · [7.16.0 Javadoc](https://dev.ultikits.com/api/7.16.0/index.html)

## 兼容性与升级

UltiTools 7.16.0 的目标环境是 **Paper 26.3 build 258 和 Java 25**；这是指定版本，不是最低版本，不支持纯 Spigot。
如果需要在不重启服务器的情况下加载新的模块 JAR，这一版本并不适合。

[公开 API 政策](COMPATIBILITY.md#what-the-version-number-means)要求至少提前一个次版本，指明将被移除的 API 并发出弃用警告。

要迁移 6.x 模块？请按[从 6.x 升级到 7.0](https://dev.ultikits.com/zh/guide/advanced/upgrading-to-7)的说明操作，并用新 API 重新构建。仅修改描述文件无法让 6.x JAR 兼容。外部插件开发者请参阅[独立 Paper 插件迁移说明](https://dev.ultikits.com/zh/guide/advanced/upgrading-to-7#external-paper-plugins)。

另请参阅[支持矩阵](COMPATIBILITY.md#support-matrix)、[启动限制](compatibility/7.0.md#two-stage-paper-startup-and-known-limitations-as-of-700)和 [7.16.0 更新说明](https://dev.ultikits.com/zh/guide/release-notes/7.16.0)。

## 社区

在 [QQ 群](https://qm.qq.com/q/i5GeDH6a7C)或 [Discord](https://discord.gg/rXCSNSc) 提问，或到 [GitHub Issues](https://github.com/UltiKits/UltiTools-Reborn/issues)报告可复现的问题。

## 参与贡献

请先阅读[贡献指南](CONTRIBUTING.md)。报告安全问题请按[安全政策](SECURITY.md)操作。

报告问题时，请提供框架版本、Paper 构建号和 Java 版本。

要从源代码构建此版本的框架，请检出 `v7.16.0` 标签，并使用 JDK 25 运行 `mvn clean package`。框架 JAR 位于 `target/UltiTools-API-7.16.0.jar`。

## 许可证

UltiTools-API 按 [MIT 许可证](LICENSE)分发。
