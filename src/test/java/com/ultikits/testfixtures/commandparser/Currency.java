package com.ultikits.testfixtures.commandparser;

/** One Java type for which two unrelated owners each supply their own parser. */
public record Currency(String owner, String id) { }
