<!-- markdownlint-configure-file {"MD013":{"line_length":240,"code_blocks":false,"tables":false},"MD033":{"allowed_elements":["details","summary","table","tr","th","td"]}} -->
<!-- markdownlint-disable MD033 -->
<!-- markdownlint-disable-next-line MD041 -->
<p align="center"><img src="https://github.com/UltiKits/UltiTools-Reborn/assets/62180110/f5e8e7d3-e97d-4d37-a9ab-ba3722dc6faa" width="120" height="120" alt="UltiTools 标志"></p>
<h1 align="center">UltiTools-API</h1>
<p align="center">UltiTools-API 是一个 Paper 插件框架：可以把功能写成由 UltiTools 加载的模块，也可以让现有的 Paper 插件接入，使用它的命令、依赖注入、数据存储和消息。<br>
<a href="#编写-ultitools-模块">编写模块</a> · <a href="#已有-paper-插件">在自己的插件中使用</a></p>
<p align="center">
  <a href="https://central.sonatype.com/artifact/com.ultikits/UltiTools-API/7.0.0"><img src="https://img.shields.io/badge/Maven_Central-7.0.0-blue?style=flat-square" alt="Maven Central: 7.0.0"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-green?style=flat-square" alt="MIT 许可证"></a>
  <img src="https://img.shields.io/badge/Paper-26.3-blue?style=flat-square" alt="Paper 26.3">
  <img src="https://img.shields.io/badge/Java-25-orange?style=flat-square" alt="Java 25">
</p>
<p align="center">
  <a href="https://qm.qq.com/q/i5GeDH6a7C"><img src="https://img.shields.io/badge/QQ-Join%20group-EB1923?style=flat-square" alt="加入 QQ 群"></a>
  <a href="https://discord.gg/rXCSNSc"><img src="https://img.shields.io/badge/Discord-Join%20server-5865F2?style=flat-square" alt="加入 Discord 服务器"></a>
</p>
<p align="center">
  <a href="https://dev.ultikits.com/zh/guide/introduction">开发文档</a> · <a href="README.md">English</a> · <a href="#快速开始">快速开始</a> ·
  <a href="https://doc.ultikits.com/module/">模块列表</a> ·
  <a href="https://github.com/UltiKits/UltiTools-Reborn/releases/tag/v7.0.0">下载</a>
</p>
<!-- markdownlint-enable MD033 -->

## 为什么选择 UltiTools？

- **不用手写命令树：**用带注解的方法签名定义子命令及其类型化参数，再用注解声明权限、发送者限制、冷却和补全（配置绑定冷却仅适用于模块），由框架生成 [Paper 的 Brigadier 命令树](https://dev.ultikits.com/zh/guide/essentials/cmd-executor)。
- **数据储存只写一套代码：**服主选择 MySQL、SQLite 或 JSON，你的代码使用相同的[注解实体和流式查询](https://dev.ultikits.com/zh/guide/essentials/data-storage)；切换后端不会迁移现有数据。
- **不用手动提交和回滚：**三种后端都支持 [`@Transactional`](https://dev.ultikits.com/zh/guide/advanced/transactions)，同一线程中加入同一插件事务的操作一起提交或回滚，不涵盖其他线程、其他插件的数据，也不涵盖发送玩家消息等副作用。
- **不用手动解析 YAML 和检查范围（仅限模块）：**用[校验注解](https://dev.ultikits.com/zh/guide/advanced/config-validation)将 YAML 绑定到有类型的字段；值越界时，框架拒绝加载模块，说明哪个字段为何不合法，且不改写服主的文件。
- **不等玩家触发就能发现声明错误：**重复命令路径、参数名不匹配等[命令声明错误](https://dev.ultikits.com/zh/guide/essentials/cmd-executor#%E8%A2%AB%E6%8B%92%E7%BB%9D%E7%9A%84%E6%A0%BC%E5%BC%8F)会在模块加载或外部插件接入时报告，而不是等到首次执行。
- **不用手动装配服务、逐个注册命令和监听器：**[组件扫描和 `@Autowired`](https://dev.ultikits.com/zh/guide/advanced/ioc-container)在模块加载或插件接入时发现带注解的组件，并在模块卸载或插件断开时清理注册项和注解调度任务。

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

两种接入方式都面向 **UltiTools-API 7.0.0、Paper 26.3 build 258 和 Java 25**。使用 JDK 25 构建，并将编译目标设为 Java 25。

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
        <version>7.0.0</version><scope>provided</scope>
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
    compileOnly 'com.ultikits:UltiTools-API:7.0.0'
    compileOnly 'io.papermc.paper:paper-api:26.3.build.258-stable'
}
java { toolchain { languageVersion = JavaLanguageVersion.of(25) } }
```

### 编写 UltiTools 模块

将此类保存为 `src/main/java/com/example/hello/HelloModule.java`。UltiTools 会在启动时调用 `registerSelf()`；此模块无需执行启动操作，返回 `true` 即可启用。

```java
package com.example.hello;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;

@UltiToolsModule(scanBasePackages = {"com.example.hello"})
public class HelloModule extends UltiToolsPlugin {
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

## 服务器运维

1. 运行 **Paper 26.3 build 258 和 Java 25**。
2. 从 [GitHub 上的 7.0.0 发布页](https://github.com/UltiKits/UltiTools-Reborn/releases/tag/v7.0.0)下载 `UltiTools-API-7.0.0.jar`，放入服务器的 `plugins/` 目录，然后启动服务器。
   除非运行时依赖库已缓存，否则首次启动需要联网。
3. 若要用面向 7.0 构建的 JAR 安装模块，请先停止服务器，将 JAR 放入 `plugins/UltiTools/plugins/`，移除旧版文件，再启动服务器。

更换 JAR 后请完整重启。`/ul reload` 只重载框架和模块的配置及消息覆盖，不会重载 JAR。

用 [`/upm` 管理模块](https://dev.ultikits.com/zh/guide/advanced/module-versioning#%E5%9C%A8%E6%9C%8D%E5%8A%A1%E5%99%A8%E4%B8%8A%E6%9B%B4%E6%96%B0%E5%92%8C%E5%8D%B8%E8%BD%BD)，将安装、更新或卸载排队到下次重启；安装或更新后的模块未能加载时，UltiTools 会回滚这次变更。
若需要远程操作，请查阅[面板集成及其能力设置](https://dev.ultikits.com/zh/guide/advanced/panel-integration)。

浏览[使用 UltiTools 开发的模块列表](https://doc.ultikits.com/module/)，并查看各模块的发布版本是否支持 7.0。

## 探索 API

- [配置文件](https://dev.ultikits.com/zh/guide/essentials/config-file)（仅限模块） · [消息与语言](https://dev.ultikits.com/zh/guide/essentials/messages)
- [定时任务](https://dev.ultikits.com/zh/guide/advanced/scheduled-tasks) · [模块事件总线](https://dev.ultikits.com/zh/guide/advanced/module-eventbus)
- [声明式 GUI](https://dev.ultikits.com/zh/guide/advanced/declarative-gui)（实验性模块功能） · [7.0.0 Javadoc](https://dev.ultikits.com/api/7.0.0/index.html)

## 兼容性与升级

UltiTools 7.0.0 的目标环境是 **Paper 26.3 build 258 和 Java 25**；这是指定版本，不是最低版本，不支持纯 Spigot。
如果需要在不重启服务器的情况下加载新的模块 JAR，这一版本并不适合。

[公开 API 政策](COMPATIBILITY.md#what-the-version-number-means)要求至少提前一个次版本，指明将被移除的 API 并发出弃用警告。

要迁移 6.x 模块？请按[从 6.x 升级到 7.0](https://dev.ultikits.com/zh/guide/advanced/upgrading-to-7)的说明操作，并用新 API 重新构建。仅修改描述文件无法让 6.x JAR 兼容。

另请参阅[支持矩阵](COMPATIBILITY.md#support-matrix)、[启动限制](COMPATIBILITY.md#two-stage-paper-startup-and-known-limitations-as-of-700)和 [7.0.0 更新说明](https://dev.ultikits.com/zh/guide/release-notes/7.0.0)。

## 社区

在 [QQ 群](https://qm.qq.com/q/i5GeDH6a7C)或 [Discord](https://discord.gg/rXCSNSc) 提问，或到 [GitHub Issues](https://github.com/UltiKits/UltiTools-Reborn/issues)报告可复现的问题。

## 参与贡献

报告问题时，请提供框架版本、Paper 构建号和 Java 版本。

要从源代码构建此版本的框架，请检出 `v7.0.0` 标签，并使用 JDK 25 运行 `mvn clean package`。框架 JAR 位于 `target/UltiTools-API-7.0.0.jar`。

## 许可证

UltiTools-API 按 [MIT 许可证](LICENSE)分发。
