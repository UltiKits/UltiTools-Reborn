# Contributing to UltiTools-API

UltiTools-API is a Paper framework for third-party developers. This guide
covers contributions to the framework itself, whether you use it as:

- A **module author** writing a module that extends `UltiToolsPlugin`.
- An **external plugin developer** keeping a regular `JavaPlugin`, declaring
  `depend: [UltiTools]`, and calling `UltiToolsAPI.connect(this)`.

The same framework contribution process applies to both groups. See the
[developer documentation](https://dev.ultikits.com) for usage guides.

## Issues and security reports

- [Open an issue](https://github.com/UltiKits/UltiTools-Reborn/issues/new/choose)
  to report a framework bug or propose a feature. For a bug, include what
  you expected, what happened, and the steps to reproduce it. If the
  behavior depends on how you use the framework, say whether you are
  writing a module or an external plugin.
- Report suspected vulnerabilities privately, not in a public issue or
  pull request. See [SECURITY.md](SECURITY.md) for the private reporting
  channel.

## Design first for core additions

If you are an external contributor adding a **new feature or a new public
API** to the core (`src/main/**` or `pom.xml`), open an issue to discuss the
design first. Wait for a maintainer to apply `design:accepted` before
opening a pull request or writing code. Maintainers do not need to open
a design issue for their own core changes.

1. Describe the problem and the proposed design in the issue. If the
   proposal adds an extension point, explain what needs to live in the
   framework and what a separate repository could provide.
2. Wait for `design:accepted`. The label means the framework maintainers
   accept the design **and are willing to maintain the result if it is
   merged**.
3. Open the pull request against `main` and put the accepted issue number
   in the template's **Accepted issue** section, for example `#1234`.

External contributors’ pull requests for core additions without an accepted
issue will be closed with a link to this guide. The design discussion lets
maintainers agree on what they are willing to maintain before implementation.

**Bug fixes and documentation changes are exempt.** You may open a pull
request directly and enter `N/A — bug fix` or `N/A — docs` in that section.

The accepted issue identifies the design you are implementing. It is separate
from **Issue closure**, which lists only issues that the PR actually closes
on merge.

## What belongs in the framework

Framework maintainers maintain the core. The core exposes only the minimal
extension points needed by developers. Optional features, such as support
for a particular language or an integration, belong in separate
repositories maintained by their contributors. The framework does not
maintain modules in those repositories.

The framework's compatibility commitment covers only its **public API and
public extension points**, not implementation internals. The public API is
covered from its first release. Each `mvn verify` runs japicmp to check
binary compatibility against the configured baseline for the previous release.
See [COMPATIBILITY.md](COMPATIBILITY.md) for the compatibility and
deprecation contract. That commitment does not extend to the modules or
integrations that use those APIs.

## Unmaintained community modules

The same policy applies to every community-maintained module repository in
the UltiKits organization. A repository is considered unmaintained if
**either** of the following is true:

- The framework has shipped **two consecutive minor releases** and the
  module still has no new compatible release.
- An issue about compatibility has gone **more than 90 days** without a
  response from a maintainer of that module.

When either condition is met:

1. The module is marked as unmaintained at the top of its README.
2. Its recommendation links are removed from the documentation site.
3. Its repository is archived as read-only.

**Framework maintainers do not take over module maintenance.** Versions
already published to Maven remain available.

## Build and verify

Use JDK 25 and Maven to build the framework. The current runtime target is
Paper 26.3 build 258 on Java 25; see the [README](README.md) for the target
and compatibility details. Run the following from the repository root:

```sh
mvn -B clean verify
```

This is the CI build command. It runs tests, packages the framework, and
runs verification checks including japicmp. For a focused test run or to
build just the packaged JAR, use these commands:

```sh
mvn test -Dtest=ClassName
mvn clean package
```

Replace `ClassName` with the test class you want to run. `package` produces
`target/UltiTools-API-<version>.jar`; it does not run the checks bound to
`verify`.

## Open a pull request

Target `main` and use the repository's pull request template. Describe
what changed and why in **Summary**, list the issues the PR closes in
**Issue closure**, and record the commands you ran and their results in
**Verification**.

In **For every contributor**, preserve each edited file's line endings
(`file <path>` before and after). Write comments, Javadoc, and the PR title
and body in English first, with Chinese as a supplement. Do not add
entries to `.github/cjk-allowlist.txt`.

External contributors can leave **Maintainer completes before merge**
unchecked. Maintainers sync changed documented behavior to the `alpha`
branch of `UltiTools-Dev-Doc` and update `FEATURES.md` and
`UAT-CHECKLIST.md` for feature changes, as applicable.

## 中文摘要

本指南适用于两类开发者：继承 `UltiToolsPlugin` 的模块作者，以及保留
普通 `JavaPlugin`、声明 `depend: [UltiTools]` 并调用
`UltiToolsAPI.connect(this)` 的外部插件开发者。

- **先讨论设计。** 外部贡献者为核心（`src/main/**` 或 `pom.xml`）添加
  新功能或新公开 API 时，先开 issue，等维护者标记 `design:accepted` 后
  再写代码、开 PR。这个标签表示维护者接受设计，并愿意维护合并后的成果。
  外部贡献者没有已接受 issue 的此类 PR 会被关闭并指向本指南。维护者自己的
  核心改动无须先开设计 issue；缺陷修复和文档改动也可以直接开 PR。
- **明确维护范围。** 核心由框架维护者维护，只提供最小扩展点；可选功能
  放在独立仓库，由贡献者维护。框架只承诺公开 API 和公开扩展点的兼容性，
  公开 API 自首次发布起受约束，每次 `mvn verify` 都用 japicmp 对照上一
  发布版本检查二进制兼容性，详见 [COMPATIBILITY.md](COMPATIBILITY.md)。
- **无人维护条款。** UltiKits 组织下的社区维护模块，若在框架连续发布
  两个次版本后仍没有兼容的新版本，或兼容性 issue 超过 90 天没有模块
  维护者回应，即视为无人维护。模块 README 顶部会标注，
  文档站会撤下推荐链接，仓库会归档为只读。框架维护者不接手，已发布到
  Maven 的版本照旧可用。该条款对所有社区维护模块一视同仁。
- **构建与提交。** 用 JDK 25 和 Maven 运行 `mvn -B clean verify`，PR
  目标为 `main`。按文件保留行尾；注释、Javadoc 和 PR 标题、正文英文
  优先，不扩充 CJK 允许列表。外部贡献者可留空维护者清单。
- **反馈。** 普通问题走 [issue](https://github.com/UltiKits/UltiTools-Reborn/issues/new/choose)，
  安全问题按 [SECURITY.md](SECURITY.md) 私下报告；开发指南见
  [文档站](https://dev.ultikits.com)。
