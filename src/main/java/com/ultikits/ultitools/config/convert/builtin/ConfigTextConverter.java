package com.ultikits.ultitools.config.convert.builtin;

import com.ultikits.ultitools.config.BareNumber;
import com.ultikits.ultitools.text.ConfigText;
import org.jetbrains.annotations.ApiStatus;

/** Stores a text that the operator writes as that text; a key without a value is an empty one. */
@ApiStatus.Internal
public final class ConfigTextConverter extends TextConverter<ConfigText> {
    /** The only instance; it has no state. */
    public static final ConfigTextConverter INSTANCE = new ConfigTextConverter();

    private ConfigTextConverter() { }

    @Override
    protected ConfigText parse(String text, BareNumber bareNumber) { return ConfigText.of(text); }

    @Override
    protected String format(ConfigText value) { return value.raw(); }

    @Override
    public String example() { return "'Hello {player}' in quotes"; }

    @Override
    public ConfigText whenEmpty() { return ConfigText.of(""); }
}
