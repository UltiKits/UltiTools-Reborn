# ULTI-TEST-INPROC-019 — Bean replacement target cannot be selected

## What happened

The module scanner could not bind the requested dependency type to a single replaceable declaration. The diagnostic names the module and type. It reports when there are no matches and names conflicting candidates when several match.

The hook also refuses two requested types that select the same declaration, or a type that already has a framework or configuration binding before scanning (for example, a config entity, `UiService`, or `UltiToolsPlugin`).

## How to fix

Request each declaration only once. Use `@ConfigOverride` for config entities rather than replacing them.

Choose a scanned component or `@Bean` result in the target module. Check its startup conditions: disabled definitions and beans inherited from the parent container are not candidates. If several definitions match, choose a more specific type instead of relying on bean priority.

## Where to read

See [Replace a module bean](../testing/in-process.md#replace-a-module-bean).
