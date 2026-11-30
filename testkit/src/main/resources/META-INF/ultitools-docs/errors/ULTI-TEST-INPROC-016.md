# ULTI-TEST-INPROC-016 — Configuration override value has the wrong type

## What happened

The literal did not parse as one YAML value, or it did not match the bundled
setting's YAML type or the config field's supported type.

## How to fix

Supply one YAML flow value with the expected type. For example, use `true`
without YAML quotes for a boolean and quote a string that resembles a boolean.
Also quote strings containing `,`, `[`, `]`, `{`, `}`, `#`, or a colon followed by a space (`: `).
For example, write `value = "'Welcome {player}'"` to keep the placeholder as text.
Supply a sequence for a list and a mapping for a map. For a custom converter,
select the `file` containing the appropriate encoded default.

## Where to read

See [Override a module setting](../testing/in-process.md#override-a-module-setting).
