package com.ultikits.ultitools.testkit.server;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.regex.Pattern;

/** The dependency-free wire format shared with the generated Paper plugin. */
final class ProbeProtocol {
    static final String PLUGIN = "UltiToolsTestProbe";
    static final String LABEL = "ultitools_test_probe";
    static final String COMMAND = "ultitoolstestprobe:" + LABEL;
    static final String TAG = "ULTITOOLS_TEST_PROBE_V1";
    static final String PLAYER_READY = "ready";
    static final String ID_PATTERN = "[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}";
    static final Pattern REPLY = Pattern.compile(
            "^(?:\\[[^\\]]*](?: \\[[^\\]]*])?:\\s*)?\\[" + PLUGIN + "]\\s+"
                    + TAG + " (" + ID_PATTERN + ") (OK|FAIL) ([-_a-zA-Z0-9]+)$");

    private ProbeProtocol() {
    }

    static String encode(String value) {
        return value.isEmpty() ? "-" : Base64.getUrlEncoder().withoutPadding()
                .encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    static String decode(String value) {
        return value.equals("-") ? "" : new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
    }
}
