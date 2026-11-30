# ULTI-TEST-INPROC-010 — External plugin connected too early

**What happened:** The plugin called `UltiToolsAPI.connect(...)` before UltiTools was enabled. The original framework message is retained.

**How to fix:** Declare the UltiTools dependency and move the connection into `onEnable()` after UltiTools is enabled.

**Where to read:** [External plugins](../testing/in-process.md#external-plugins).
