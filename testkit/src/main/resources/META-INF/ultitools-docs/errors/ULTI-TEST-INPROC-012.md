# ULTI-TEST-INPROC-012 — External plugin shutdown failed

**What happened:** MockBukkit could not disable the plugin, or UltiTools still held its adapter when the test kit checked it.

**How to fix:** Call `UltiToolsAPI.disconnect(this)` in `onDisable()` and check the original exception for shutdown errors.

**Where to read:** [External plugins](../testing/in-process.md#external-plugins).
