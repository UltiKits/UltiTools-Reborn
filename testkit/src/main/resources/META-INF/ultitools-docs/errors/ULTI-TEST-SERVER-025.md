# ULTI-TEST-SERVER-025: Test player could not join or act

## What happened

`RealServer.join` or a `TestPlayer` method could not be carried out. The message names the reason, for example
a login listener that refused the player, a player that is already disconnected or joined before the server
stopped, or no open screen to click.

## How to fix

If the message says that test players do not support this Paper version yet, it lists the server members that
changed. `join` uses Paper's internal classes and works on the Paper versions the framework supports.
Choose one of them with `ultitools.test.paperServer`. Tests that do not call `join` keep working.

Otherwise, fix the reason in the message. Inspect `console.log` for login or plugin errors.

## Where to read

See "Test players" in `server-tests.md` and the `TestPlayer` Javadoc for this version of the test kit.
