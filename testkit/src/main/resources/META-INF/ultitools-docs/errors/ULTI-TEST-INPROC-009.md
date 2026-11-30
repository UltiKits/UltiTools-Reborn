# ULTI-TEST-INPROC-009 — External plugin did not connect

**What happened:** The external plugin did not connect to UltiTools during startup.

**How to fix:** Call `UltiToolsAPI.connect(this)` in its `onEnable()` method. The kit does not connect plugins on their behalf.

**Where to read:** [External plugins](../testing/in-process.md#external-plugins).
