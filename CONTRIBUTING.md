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

## Every pull request closes an issue

Every pull request must close an open issue in this repository. This includes
bug fixes and documentation. If there is no issue yet, open one yourself first;
that counts. The required `PR spec` check fails without `Closes #123` in the
description.

## Design first for core additions

If you want to add a **new feature or a new public API** to any part of the
framework, including the test kit, open an issue to discuss the design first.
Wait for the `design:accepted` label before writing code or opening a pull
request. Only the project owner, @wisdommen, can skip this step. Other
maintainers cannot.

1. Describe the problem and the proposed design in the issue. If the
   proposal adds an extension point, explain what needs to live in the
   framework and what a separate repository could provide.
2. Wait for `design:accepted`. The label means the framework maintainers
   accept the design **and are willing to maintain the result if it is
   merged**. When accepting it, the project owner says in the issue who can
   write it.
3. Open the pull request against `main` and put the accepted issue number
   in the template's **Accepted issue** section, for example `#1234`.

**Bug fixes and documentation changes do not need an accepted design.** Enter
`N/A — bug fix` or `N/A — docs` in that section. They still need an open issue
to close.

The accepted issue identifies the design you are implementing. It can be
different from the issues in **Issue closure**, which lists only issues that the
PR actually closes on merge.

### Large features

Only long-term contributors invited by the project owner can send a pull request
for a large feature, and its design must be accepted first. The owner says in the
issue whether a feature is large.

Anyone can still propose one. If it is accepted, the project owner or an invited
contributor writes it and credits you for the idea.

### When a pull request is closed

A pull request for a new feature, a new public API or a large feature without an
accepted design will be closed with a link to this guide. If a pull request for a
bug fix or documentation has no issue to close, we will ask you to add one.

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

Write compatibility notes in the page of the current minor version,
`compatibility/X.Y.md`. When you add, rename, remove or reorder its `##`
headings, update the matching list in
[`compatibility/section-order.json`](compatibility/section-order.json) in the
same commit. A new page also needs a row in the table in
[COMPATIBILITY.md](COMPATIBILITY.md#notes-by-version-and-topic). CI allows a new
`X.Y.0-SNAPSHOT` to start without the page and the list.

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
runs verification checks including japicmp. Unit tests run in one JVM per CPU
core; to check whether a failure comes from that, rerun with
`-Dsurefire.forkCount=1`. For a focused test run or to
build just the packaged JAR, use these commands:

```sh
mvn test -Dtest=ClassName
mvn clean package
```

Replace `ClassName` with the test class you want to run. `package` produces
`target/UltiTools-API-<version>.jar`; it does not run the checks bound to
`verify`.

## Open a pull request

Target `main` and use the repository's pull request template. Write the title
and body in English only. The `PR spec` check fails if one of these is missing:

- **Issue closure**: `Closes #123`, with the number of an open issue in this
  repository.
- **What and why**: what you changed and the reason.
- **Threat model**: what could go wrong and how you handle it, or why there is no
  risk.
- **Tests**: the commands you ran and their results.
- `UAT: required — <reason>` or `UAT: not required — <reason>`. UAT means trying
  the change by hand on a real server.
- `Breaking: none`, or what stops working for existing users.
- `Docs: none`, or a link to the documentation change.

Write each of the last three on its own line, once. Start the line with `UAT:`,
`Breaking:` or `Docs:`, with no bullet or backticks. Text inside `<!-- -->` does
not count, and neither does a `Closes` line inside backticks or a code block.

In **For every contributor**, preserve each edited file's line endings
(`file <path>` before and after). Comments and Javadoc under `src/main` are English only.
Do not add entries to `.github/cjk-allowlist.txt`.

External contributors can leave **Maintainer completes before merge**
unchecked. Maintainers sync changed documented behavior to the `alpha`
branch of `UltiTools-Dev-Doc` and update the
[feature inventory](maintainers/features/README.md) and the
[UAT checklist](maintainers/uat/README.md) for feature changes, as applicable.

## AI tools and automated accounts

You can use AI tools. The same rules apply to everyone:

- Under **AI use**, name the tools and say which parts they wrote. If you used
  none, write `None`.
- If the account is automated, say so there.
- Include tests when you change code.
- Be ready to answer review comments.

If something is missing, we will ask you to add it. If you cannot, the pull
request will be closed.

## After you open it

- Your pull request gets one review. [REVIEW.md](REVIEW.md) says what reviewers
  look for.
- For small things, such as wording, a missing note, a missing test or catching
  up with `main`, a maintainer may push to your branch and say in the pull
  request what changed. Please keep "Allow edits by maintainers" on.
- For larger things, we ask you to make the change.
- If you do not reply for 14 days, a maintainer may continue the work in a new
  pull request, keeping your commits and your name on them, or close yours.
  You can ask us to reopen a closed pull request.
