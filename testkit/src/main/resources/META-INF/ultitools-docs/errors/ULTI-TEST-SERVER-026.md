# ULTI-TEST-SERVER-026: Expected screen did not open

## What happened

`TestPlayer.awaitScreen` did not see a screen with the expected plain-text title within 30 seconds, or the player
was disconnected while it waited. The message names the screen that is open and the connection state.

## How to fix

Compare the title without colors or formatting; the match is exact. Check that the command or event that opens the
screen ran for this player, and inspect `console.log` for errors.

## Where to read

See "Test players" in `server-tests.md` and the `TestPlayer` Javadoc for this version of the test kit.
