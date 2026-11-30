# ULTI-TEST-INPROC-009 — Missing Paper API on the test class path

**What happened:** `@UltiToolsTest` cannot load a required Paper API class.
The test kit declares Paper as `provided`, so it does not add Paper API to a
module's Maven test class path transitively.

**How to fix:** Declare `io.papermc.paper:paper-api` with scope `provided` and
add the PaperMC repository, following the Maven example in the
[UltiTools-API README](https://github.com/UltiKits/UltiTools-Reborn#readme).
Use the Paper API version documented for your UltiTools-API version. Do not
package Paper API in your module. For Gradle, ensure the dependency is on the
test class path as well as the main compile class path.

**Where to read:** [In-process module testing](../testing/in-process.md).
