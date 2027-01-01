# Supplemental checks

Part of the [feature inventory](README.md).

## 6.5.0 supplemental acceptance surfaces

Retired for 7.0.0: `ultitools.i18n.declared-missing.warns-once`,
`ultitools.i18n.declared-missing.alias-merged`,
`ultitools.i18n.declared-missing.disk-copy-does-not-mask`,
`ultitools.i18n.complete-declaration.silent`. The two legacy declaration forms and their missing-resource check were removed.

| ID | Feature | Kind | How to reach | Permission | Target | Tier | Manual | Source |
|---|---|---|---|---|---|---|---|---|
| ultitools.cloud.error-report.listener | As of 7.14.1, a listener failure reports EVENT with the event name from Paper or unknown if unavailable. Module attribution is unchanged. | gate | Throw from a registered listener with reporting enabled | n/a | n/a | admin | none | SystemLogHandler#eventTrigger |
| ultitools.cloud.error-report.module-command | Command failures are attributed to the loaded module owning the concrete command class JAR. | gate | dedicated acceptance probe | n/a | n/a | admin | brief | BaseCommandExecutor#reportCommandExecutionError, ErrorReportCollector#reportErrorFromClass |
| ultitools.cloud.error-report.module-cooldown | An unresolved config-bound cooldown refuses dispatch, logs the failure and produces one error report attributed to the module that owns the executor. | gate | Invoke a module command whose config-bound cooldown was not resolved by host registration | n/a | n/a | admin | brief | CooldownValidator#unresolvedBinding, ErrorReportCollector#reportErrorFromClass, SystemLogHandler#publish |
| ultitools.cloud.error-report.queue-overflow | When the 200-report queue rejects a report, the collector logs the drop without waiting for a drain. It logs at most one line per second; additional drops, including failed requeues, are counted on the next eligible rejection, drain, or periodic deduplication reset. | gate | Overfill the queue and drain while producers refill the available slots, or wait for the reset | n/a | n/a | admin | brief | ErrorReportCollector#reportError, ErrorReportCollector#drainReports, ErrorReportCollector#resetDedupWindow |
| ultitools.cloud.error-report.exception-catch-bean | A proxied @ExceptionCatch bean failure retains its owning module identity. | gate | dedicated acceptance probe | n/a | n/a | admin | brief | ExceptionInterceptor#handleCaughtException, ErrorReportCollector#reportErrorFromClass |
| ultitools.cloud.error-report.non-module-null | A plain Bukkit plugin error is not assigned to an UltiTools module; moduleName is JSON null. | gate | dedicated acceptance probe | n/a | n/a | admin | brief | SystemLogHandler#publish, ErrorReportCollector#moduleIdentifierOf, AgentEventEncoders#errorReport |
| ultitools.cloud.error-report.identifier-fallback | A missing or invalid identify-string falls back to the valid normalized plugin.yml name. | gate | dedicated acceptance probe | n/a | n/a | admin | brief | ModuleIds#of, ErrorReportCollector#reportErrorFromClass |
| ultitools.cloud.error-report.same-shape-two-modules | Identical exception shapes from different loaded modules are neither deduplicated nor sampled as one module. | gate | dedicated acceptance probe | n/a | n/a | admin | brief | ErrorReportCollector#computeFingerprint, ErrorReportCollector#groupKeyOf, ErrorReportCollector#drainErrorReportPayloads |
| ultitools.cloud.error-report.jar-path-with-space | Module ownership attribution handles a code-source JAR filename containing spaces. | gate | dedicated acceptance probe | n/a | n/a | admin | brief | ErrorReportCollector#reportErrorFromClass, PluginManager#resolveErrorReportJar |
| ultitools.cloud.error-report.truncated-message | Error messages are bounded in UTF-16 units without splitting a surrogate pair. | gate | dedicated acceptance probe | n/a | n/a | admin | brief | ErrorReportCollector#createReport, AgentEventEncoders#cut |
| ultitools.cloud.command.console-only-execute-run | An allowed synchronous execute wrapper cannot reach the console-only UltiCloud logout body. | gate | dedicated acceptance probe | n/a | n/a | admin | brief | CommandInvocation#refused, CommandExecutionManager#refusePanelCommand |
| ultitools.cloud.player-action.teleport-once | A coordinate teleport yields one result, not both an immediate and a second completion result. | gate | dedicated acceptance probe | n/a | n/a | admin | brief | PlayerActionHandler#handle, PlayerActionHandler#runTeleport, PlayerActionHandler#succeed |
| ultitools.cloud.player-action.teleport-late-audit | As of 7.7.0, the 25-second reply deadline writes `UNKNOWN` to the action log without cancelling the teleport. The eventual outcome writes `ALLOWED` or `DENIED` without sending a second result. | gate | an admitted remote teleport that has not finished after 25 seconds | n/a | n/a | admin | brief | PlayerActionHandler#runTeleport, RemoteActionLog.Entry#unknown |
| ultitools.cloud.hello.prerelease-module-version | Module capability advertisement derives the numeric contract version from the module version, including a prerelease string. | gate | dedicated acceptance probe | n/a | n/a | admin | brief | ModuleCapabilities#names, ModuleCapabilities#version |
