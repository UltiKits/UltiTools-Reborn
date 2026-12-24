/**
 * Module-defined command argument parsers.
 * A module or connected external plugin supplies a
 * {@link com.ultikits.ultitools.abstracts.command.parser.TypeParser} component for a Java type not
 * covered by the command engine's built-in mapping. A parser can also be registered for all owners
 * in {@link com.ultikits.ultitools.abstracts.command.parser.TypeParserRegistry} during initialization.
 * As of 7.0.0, built-in types use Brigadier and Paper argument types, not registry entries;
 * in particular, Location uses native coordinates rather than the 6.x comma-delimited syntax.
 * As of 7.10.0, {@link java.time.Duration} has a built-in syntax that applies only while no parser,
 * registered or a component of the command's owner, serves it; see {@link com.ultikits.ultitools.annotations.command.CmdParam}.
 * Parser rejections use {@link com.ultikits.ultitools.abstracts.command.parser.TypeParseException}.
 *
 * @since 6.2.0
 */
package com.ultikits.ultitools.abstracts.command.parser;
