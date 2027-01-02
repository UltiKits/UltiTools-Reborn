package com.ultikits.ultitools.testkit.server;

/** Keeps the required remediation and the packaged page together for every server diagnostic. */
@org.jetbrains.annotations.ApiStatus.Internal
public enum ServerDiagnostic {
    EULA("001", "Read https://aka.ms/MinecraftEULA. If you agree, set ultitools.test.acceptMojangEula=true"
            + " or ULTITOOLS_ACCEPT_MOJANG_EULA=true."),
    CONFIGURATION("002", "Use positive integer timeouts, non-blank single-line assertion inputs, and a public HTTP(S) paperContact URL."),
    ARTIFACT("003", "Run mvn verify with Failsafe and a provided UltiTools-API dependency. If needed,"
            + " pass the exact built project JAR via ultitools.test.moduleJar."),
    DOWNLOAD("004", "Check the named cache lock, cache permissions, or access to Paper Fill and Mojang, and a server URL"
            + " you set yourself. Read bundle.log if named, then retry."),
    CHECKSUM("005", "Retry the download. Do not run an unverified JAR; if it persists, check the Paper download service, or for a"
            + " server URL you set yourself, where the file and its SHA-256 come from."),
    SERVER_IO("006", "Check Java and write access to the test run directory. Inspect console.log if the server was launched."),
    START_TIMEOUT("007", "Inspect console.log for startup errors or slow library resolution; increase startupTimeoutSeconds if needed."),
    EXIT("008", "Inspect console.log, verify that the deployed JARs target this Paper build and fix the reported server error."),
    STOP_TIMEOUT("009", "Inspect console.log for blocked shutdown work. Increase shutdownTimeoutSeconds only if the server is still progressing."),
    INTERRUPTED("010", "Rerun the test if the interruption was unintended."),
    PROCESS_LEAK("011", "Check the reported process IDs and terminate any still-running test processes before retrying."),
    REPORT("012", "Make the test run directory writable and rerun the tests."),
    MODULE_NOT_LOADED("013", "Use the descriptor's exact module name. Check console.log for why the staged module was not loaded."),
    COMMAND_NOT_REGISTERED("014", "Use the exact registered root label. Check project startup and the command registration settings."),
    LOG_ERRORS("015", "Fix the reported errors. If an entry is expected, allow a narrow literal substring of its opening line."),
    PROBE("016", "Check console.log for probe loading or protocol errors, and ensure Paper is still running and responsive."),
    CONSOLE_COMMAND("017", "Check the command label, arguments and sender requirements; inspect console.log for details."),
    EXTERNAL_DEPENDENCY("018", "Declare depend: [UltiTools] in plugin.yml, or a required dependencies.server.UltiTools entry in paper-plugin.yml."),
    EXTERNAL_NOT_CONNECTED("019", "Check console.log for enable or connection failures. Call UltiToolsAPI.connect(this) in onEnable()."),
    ADDITIONAL_NOT_FOUND("020", "Declare a test or provided dependency and use groupId:artifactId, point to an existing project-relative JAR,"
            + " or append #sha256=<64 hex digits> to an HTTP(S) URL."),
    ADDITIONAL_AMBIGUOUS("021", "Keep exactly one matching JAR on the test classpath, or select the exact JAR with a path."),
    ADDITIONAL_DESCRIPTOR("022", "Use a built module or plugin JAR with a valid root plugin.yml or paper-plugin.yml."),
    ADDITIONAL_ALREADY_STAGED("023", "Remove the project or UltiTools-API JAR from alsoInstall; both are installed automatically."),
    ADDITIONAL_DUPLICATE("024", "List each additional JAR only once, whether by coordinate or by path."),
    PLAYER("025", "Read the reason above. If server members are missing, this test kit's join does not support that Paper"
            + " version yet; other server tests are unaffected."),
    SCREEN_NOT_OPEN("026", "Compare the plain title and state above with the expected screen. Check console.log for errors"
            + " in the code that opens it."),
    ADDITIONAL_DOWNLOAD("027", "Check the URL and network access, then retry; a cached copy needs no network. If the SHA-256 differs,"
            + " verify the file's origin before changing the expected value."),
    SEED("028", "Point seed to an existing directory that holds only server data. Leave out .ultikits."
            + " Install JARs with alsoInstall, not through the seed."),
    NOT_RUNNING("029", "Call start() before using the server; call stop(), kill() or restart() only while it runs.");

    private final String code;
    private final String fix;

    ServerDiagnostic(String number, String fix) {
        this.code = "ULTI-TEST-SERVER-" + number;
        this.fix = fix;
    }

    String page() {
        return "errors/" + code + ".md";
    }

    public String message(String happened) {
        return message(happened, fix);
    }

    private String message(String happened, String remedy) {
        return "[%s] What happened: %s%nHow to fix: %s%nWhere to read: META-INF/ultitools-docs/%s in the test kit JAR."
                .formatted(code, happened, remedy, page());
    }

    Failure failure(String happened) {
        return failure(happened, null);
    }

    Failure failure(String happened, Throwable cause) {
        return new Failure(this, happened, fix, cause);
    }

    Failure failureWithFix(String happened, String remedy) {
        return new Failure(this, happened, remedy, null);
    }

    static final class Failure extends IllegalStateException {
        private final ServerDiagnostic diagnostic;
        private final String happened;
        private final String remedy;

        private Failure(ServerDiagnostic diagnostic, String happened, String remedy, Throwable cause) {
            super(diagnostic.message(happened, remedy), cause);
            this.diagnostic = diagnostic;
            this.happened = happened;
            this.remedy = remedy;
        }

        ServerDiagnostic diagnostic() {
            return diagnostic;
        }

        Failure withDetails(String details) {
            var enriched = new Failure(diagnostic, happened + "\n" + details, remedy, getCause());
            enriched.setStackTrace(getStackTrace());
            for (Throwable suppressed : getSuppressed()) {
                enriched.addSuppressed(suppressed);
            }
            return enriched;
        }
    }
}
