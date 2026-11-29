<img src="https://github.com/UltiKits/UltiTools-Reborn/assets/62180110/f5e8e7d3-e97d-4d37-a9ab-ba3722dc6faa" width="64" height="64" alt="UltiTools logo">

# UltiTools-API

UltiTools-API is a Minecraft Paper plugin framework for module authors. It handles command and listener registration, dependency injection, configuration, and data storage so you can focus on what your module does.

[![Maven Central: 7.0.0](https://img.shields.io/badge/Maven_Central-7.0.0-blue)](https://central.sonatype.com/artifact/com.ultikits/UltiTools-API/7.0.0)
[![MIT license](https://img.shields.io/badge/License-MIT-green)](LICENSE)

[Developer docs](https://dev.ultikits.com/guide/introduction) · [中文文档](https://dev.ultikits.com/zh/guide/quick-start) · [Download for your server](#for-server-operators)

## Quick start for module authors

This example targets **UltiTools-API 7.0.0 on Paper 26.3 build 258 with Java 25**. Create an independent Java project and build it with JDK 25, targeting Java 25.

### 1. Add the dependencies

Add these entries to your `pom.xml`. UltiTools-API comes from Maven Central; Paper API comes from the PaperMC repository. Both are `provided` because the running server supplies them. Do not bundle either one into your module JAR.

```xml
<repositories>
    <repository>
        <id>papermc</id>
        <url>https://repo.papermc.io/repository/maven-public/</url>
    </repository>
</repositories>

<dependencies>
    <dependency>
        <groupId>com.ultikits</groupId>
        <artifactId>UltiTools-API</artifactId>
        <version>7.0.0</version>
        <scope>provided</scope>
    </dependency>
    <dependency>
        <groupId>io.papermc.paper</groupId>
        <artifactId>paper-api</artifactId>
        <version>26.3.build.258-stable</version>
        <scope>provided</scope>
    </dependency>
</dependencies>
```

Use a Maven Compiler Plugin that supports `release` and set `<maven.compiler.release>25</maven.compiler.release>` in your POM's `<properties>`.

For Gradle, use `compileOnly` with the same two dependencies:

```groovy
repositories {
    mavenCentral()
    maven { url = uri('https://repo.papermc.io/repository/maven-public/') }
}

dependencies {
    compileOnly 'com.ultikits:UltiTools-API:7.0.0'
    compileOnly 'io.papermc.paper:paper-api:26.3.build.258-stable'
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}
```

### 2. Write the module

Save this class as `src/main/java/com/example/hello/HelloModule.java`. UltiTools calls `registerSelf()` at startup; this module has no startup work and returns `true` to enable.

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

Create `src/main/resources/plugin.yml` so it ends up at the root of the module JAR:

```yaml
name: HelloModule
version: '1.0.0'
main: com.example.hello.HelloModule
api-version: 700
```

`700` is the integer **UltiTools module API level**, not Paper's `api-version`. An UltiTools module extends `UltiToolsPlugin`, not `JavaPlugin`.

### 3. Build and load it

1. Run `mvn clean package` in your module project and take its JAR from `target/`.
2. With the server stopped and [UltiTools installed](#for-server-operators), put the module JAR in `plugins/UltiTools/plugins/`. Create the directory if it does not exist yet.
3. Start the server and run `ul list` from the server console. `HelloModule` should appear in the list.

This example is adapted from the [developer quick start](https://dev.ultikits.com/guide/quick-start), which also walks through project setup.

### Already have a Bukkit plugin?

Keep your `JavaPlugin` on supported Paper. In its `plugin.yml`, declare `depend: [UltiTools]`, then call `UltiToolsAPI.connect(this)` from `onEnable()` and `UltiToolsAPI.disconnect(this)` from `onDisable()`. See the [External Plugin API guide](https://dev.ultikits.com/guide/advanced/external-plugin-api) for optional integration and differences from modules.

## For server operators

1. Run **Paper 26.3 build 258 with Java 25**.
2. Download `UltiTools-API-7.0.0.jar` from the [7.0.0 GitHub release](https://github.com/UltiKits/UltiTools-Reborn/releases/tag/v7.0.0), put it in the server's `plugins/` directory, and start the server. The first start needs network access unless the runtime libraries are already cached.
3. To install a module manually, use a JAR built for 7.0, place it under `plugins/UltiTools/plugins/`, and start the server again. Remove the old copy when replacing a JAR.

Use a full restart after changing JARs. `/ul reload` reloads configuration and message overrides, not JARs. UltiTools 7.0.0 targets the exact Paper build above, not a range; plain Spigot is not supported.

## Explore the API

| If you want to… | Start here |
| --- | --- |
| Define annotated commands with Paper's Brigadier command tree | [Commands](https://dev.ultikits.com/guide/essentials/cmd-executor) |
| Discover and inject services | [Dependency injection](https://dev.ultikits.com/guide/advanced/ioc-container) |
| Bind YAML to typed settings | [Configuration](https://dev.ultikits.com/guide/essentials/config-file) |
| Store data in SQLite, MySQL, or JSON | [Data storage](https://dev.ultikits.com/guide/essentials/data-storage) · [Transactions](https://dev.ultikits.com/guide/advanced/transactions) |
| Schedule work or communicate between modules | [Scheduling](https://dev.ultikits.com/guide/advanced/scheduled-tasks) · [Module EventBus](https://dev.ultikits.com/guide/advanced/module-eventbus) |
| Build inventory screens or render localized text | [Declarative GUI](https://dev.ultikits.com/guide/advanced/declarative-gui) · [Messages](https://dev.ultikits.com/guide/essentials/messages) |

For method signatures, see the [7.0.0 Javadoc](https://dev.ultikits.com/api/7.0.0/index.html).

## Compatibility and upgrades

Migrating a module from 6.x? Follow [Upgrading from 6.x to 7.0](https://dev.ultikits.com/guide/advanced/upgrading-to-7) and rebuild against the new API. Changing the descriptor alone does not make a 6.x JAR compatible.

See the [compatibility policy](COMPATIBILITY.md) for the support matrix and startup limitations, and the [7.0.0 release notes](https://dev.ultikits.com/guide/release-notes/7.0.0) for what changed in this release.

## Contributing

Use [GitHub Issues](https://github.com/UltiKits/UltiTools-Reborn/issues) to report reproducible bugs or suggest improvements. Include the framework version, Paper build, and Java version when reporting a bug.

To build the released framework from source, check out the `v7.0.0` tag and run `mvn clean package` with JDK 25. The framework JAR is `target/UltiTools-API-7.0.0.jar`.

## License

UltiTools-API is distributed under the [MIT License](LICENSE).
