# ULTI-TEST-INPROC-018 — Missing Paper API on the test class path

**What happened:** `@UltiToolsTest` cannot load a required Paper API class.
The test kit declares Paper as `provided`, so it does not add Paper API to a
consumer's Maven test class path transitively. If a test method takes a
`ServerMock` parameter, JUnit can fail during discovery with
`NoClassDefFoundError: org/bukkit/Server` before the extension can report 018.
If Paper is also absent at compile time, the test may not compile.

**How to fix:** Declare `io.papermc.paper:paper-api` with scope `provided` and
add the PaperMC repository, following the Maven example in the
[UltiTools-API README](https://github.com/UltiKits/UltiTools-Reborn#readme).
Use the Paper API version documented for your UltiTools-API version. Do not
bundle Paper API in your module or plugin JAR. For Gradle, keep `compileOnly` for main sources and
add the same Paper API coordinate to `testImplementation` for test compilation and execution.

**Where to read:** [In-process testing](../testing/in-process.md).
