package com.ultikits.ultitools.text;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** A text that the operator writes in a configuration file. @since 7.13.0 */
public final class ConfigText implements Text {
    private final String raw;
    private final List<Arg> args;

    private ConfigText(String raw, List<Arg> args) {
        this.raw = Objects.requireNonNull(raw, "raw");
        this.args = args;
    }

    public static ConfigText of(String raw) { return new ConfigText(raw, List.of()); }

    public String raw() { return raw; }

    public List<Arg> args() { return args; }

    public Text with(Arg... values) { return new ConfigText(raw, Arrays.asList(values)); }
}
