package com.ultikits.ultitools.testkit.internal;

import org.jetbrains.annotations.ApiStatus;

/** Diagnostics for the in-process layer, separate from real-server failures. */
@ApiStatus.Internal
public enum InProcessDiagnostic {
    CONFIGURATION("001", "List at least one module or external plugin class in @UltiToolsTest, without duplicates; do not install a second Bukkit server."),
    VERSION("002", "Use an ultitools-testkit version on the same major.minor line as UltiTools-API, with one API dependency."),
    BOOT("003", "Check the exception and bootstrap log. Check each module's plugin.yml, compiled classes and API level."),
    BOOTSTRAP_CONTENT("004", "Verify bootstrap content on real Paper with @UltiToolsServerTest."),
    REGISTRATION("005", "Check the module's registration log, its declared dependencies, and the order in @UltiToolsTest."),
    INJECTION("006", "Use an instance field whose type resolves to one bean in the listed modules; mark genuinely optional fields required = false."),
    UNIMPLEMENTED("007", "Use a MockBukkit-supported operation or verify this behavior on real Paper."),
    TEARDOWN("008", "Check the shutdown cause or the reported temporary directory and its permissions before rerunning."),
    EXTERNAL_NOT_CONNECTED("009", "Call UltiToolsAPI.connect(this) in the external plugin's onEnable()."),
    EXTERNAL_BEFORE_FRAMEWORK("010", "Declare UltiTools as a dependency and call connect from onEnable(), after UltiTools is enabled."),
    EXTERNAL_LOAD("011", "Check the external plugin's descriptor, main class and startup exception."),
    EXTERNAL_TEARDOWN("012", "Check the shutdown cause. Do not reconnect to UltiTools during onDisable()."),
    WALL_CLOCK_SCHEDULE("013", "Verify real wall-clock cadence on Paper instead of advancing MockBukkit ticks."),
    MISSING_MESSAGE("014", "Check the key, its namespace, and the owning plugin's bundled catalogue and locale fallbacks."),
    CONFIG_KEY("015", "Select a listed module and one key in its bundled YAML or annotated config entity."),
    CONFIG_VALUE("016", "Supply one YAML value of the setting's expected type; quote strings that look like numbers or booleans "
            + "or contain , [ ] { } # or a colon followed by a space, e.g. value = \"'Welcome {player}'\"."),
    CONFIG_FILES("017", "Check that the module's bundled YAML is readable and the test's temporary directory is writable."),
    PAPER_API_MISSING("018", "Declare io.papermc.paper:paper-api with provided scope and the PaperMC repository as shown in the UltiTools-API README."
            + " In Gradle, also add it to testImplementation."),
    BEAN_TARGET("019", "Select one matching component or @Bean declaration in the target module; narrow the type if multiple candidates match."),
    BEAN_DUPLICATE("020", "Keep only one replacement for each module class and dependency type."),
    BEAN_INSTANCE("021", "Supply a non-null stand-in that is an instance of the requested dependency type."),
    BEAN_MODULE("022", "Select a module main class listed in @UltiToolsTest; external plugins are not module replacement targets."),
    STORAGE_FAULT_TARGET("023", "Name an entity that a listed module or connected external plugin owns and stores in SQLite."),
    STORAGE_FAULT_UNUSED("024", "Check that the code under test reaches that write before the test method ends. In a transaction, "
            + "only commit() supports applyThenFailWith; insertAll, updateAll and Query.delete run in one.");

    private final String code;
    private final String fix;

    InProcessDiagnostic(String number, String fix) {
        this.code = "ULTI-TEST-INPROC-" + number;
        this.fix = fix;
    }

    /** Formats the diagnostic with its default remediation. */
    public String message(String happened) {
        return message(happened, "");
    }

    /** Formats the diagnostic with optional case-specific remediation. */
    public String message(String happened, String additionalFix) {
        return "[%s] What happened: %s%nHow to fix: %s%nWhere to read: META-INF/ultitools-docs/errors/%s.md in the test kit JAR."
                .formatted(code, happened, fix + additionalFix, code);
    }

    Failure failure(String happened, Throwable cause) {
        return new Failure(message(happened), cause);
    }

    static final class Failure extends IllegalStateException {
        Failure(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
