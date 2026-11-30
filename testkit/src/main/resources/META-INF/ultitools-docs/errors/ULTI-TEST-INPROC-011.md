# ULTI-TEST-INPROC-011 — External plugin could not be loaded or enabled

**What happened:** MockBukkit could not load or enable the listed plugin main class.

**How to fix:** Check the exception and the `main` in the plugin descriptor. Use a non-final main class with a public no-argument constructor for class-based loading.

**Where to read:** [External plugins](../testing/in-process.md#external-plugins).
