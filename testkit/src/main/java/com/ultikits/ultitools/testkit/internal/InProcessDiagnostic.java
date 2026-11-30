package com.ultikits.ultitools.testkit.internal;

import org.jetbrains.annotations.ApiStatus;

/** Diagnostics for the in-process layer, separate from real-server failures. */
@ApiStatus.Internal
public enum InProcessDiagnostic {
    CONFIGURATION("001", "Specify at least one distinct module in @UltiToolsTest; do not install a second Bukkit server."),
    VERSION("002", "Use an ultitools-testkit version on the same major.minor line as UltiTools-API, with one API dependency."),
    BOOT("003", "Check the exception and bootstrap log. Check each module's plugin.yml, compiled classes and API level."),
    BOOTSTRAP_CONTENT("004", "Verify bootstrap content on real Paper with @UltiToolsServerTest."),
    REGISTRATION("005", "Check the module's registration log, its declared dependencies, and the order in @UltiToolsTest."),
    INJECTION("006", "Use an instance field whose type resolves to one bean in the listed modules; mark genuinely optional fields required = false."),
    UNIMPLEMENTED("007", "Use a MockBukkit-supported operation or verify this behavior on real Paper."),
    TEARDOWN("008", "Check the cause for a failure in plugin shutdown or MockBukkit cleanup before rerunning."),
    WALL_CLOCK_SCHEDULE("013", "Verify real wall-clock cadence on Paper instead of advancing MockBukkit ticks."),
    MISSING_MESSAGE("014", "Check the key, its namespace, and the owning plugin's bundled catalogue and locale fallbacks.");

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
        private Failure(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
