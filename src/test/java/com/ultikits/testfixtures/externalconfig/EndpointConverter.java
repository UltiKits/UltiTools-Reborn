package com.ultikits.testfixtures.externalconfig;

import com.ultikits.ultitools.config.convert.ConfigConverter;
import com.ultikits.ultitools.config.convert.ConfigConverterFor;
import com.ultikits.ultitools.config.convert.ConversionContext;
import java.net.URI;

@ConfigConverterFor(URI.class)
public class EndpointConverter implements ConfigConverter<URI> {
    @Override public Object toPlain(URI value, ConversionContext context) { return value.toString(); }
    @Override public URI fromPlain(Object value, ConversionContext context) { return URI.create(value.toString()); }
}
