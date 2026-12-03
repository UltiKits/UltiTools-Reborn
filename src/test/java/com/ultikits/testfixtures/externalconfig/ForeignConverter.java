package com.ultikits.testfixtures.externalconfig;

import com.ultikits.ultitools.config.convert.ConfigConverter;
import com.ultikits.ultitools.config.convert.ConfigConverterFor;
import com.ultikits.ultitools.config.convert.ConversionContext;
import java.time.Duration;

@ConfigConverterFor(Duration.class)
public class ForeignConverter implements ConfigConverter<Duration> {
    @Override public Object toPlain(Duration value, ConversionContext context) { return value.toString(); }
    @Override public Duration fromPlain(Object value, ConversionContext context) { return Duration.parse(value.toString()); }
}
