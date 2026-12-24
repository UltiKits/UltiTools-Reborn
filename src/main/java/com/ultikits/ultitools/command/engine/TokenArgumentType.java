package com.ultikits.ultitools.command.engine;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.papermc.paper.command.brigadier.argument.CustomArgumentType;

/** A whitespace-delimited Unicode token, or a Brigadier double-quoted string. */
final class TokenArgumentType implements CustomArgumentType<String, String> {
    /** Same server syntax; the client does not mark punctuation red, as with {@link RawArgumentType#TERMINAL}. */
    static final TokenArgumentType TERMINAL = new TokenArgumentType(StringArgumentType.greedyString());

    private final StringArgumentType nativeType;

    TokenArgumentType() { this(StringArgumentType.string()); }

    private TokenArgumentType(StringArgumentType nativeType) { this.nativeType = nativeType; }

    @Override public String parse(StringReader reader) throws CommandSyntaxException {
        if (reader.canRead() && reader.peek() == '"') return reader.readQuotedString();
        return readUnquotedToken(reader);
    }

    static String readUnquotedToken(StringReader reader) throws CommandSyntaxException {
        int start = reader.getCursor();
        while (reader.canRead() && !Character.isWhitespace(reader.peek())) reader.skip();
        if (reader.getCursor() == start) throw CommandSyntaxException.BUILT_IN_EXCEPTIONS.readerExpectedSymbol().createWithContext(reader, "token");
        return reader.getString().substring(start, reader.getCursor());
    }

    /** Writes a value so that {@link #parse} returns it, adding quotes only if it would not otherwise. */
    static String write(String value) {
        boolean quotes = value.startsWith("\"") || value.chars().anyMatch(Character::isWhitespace);
        return quotes ? quote(value) : value;
    }

    static String quote(String value) { return openQuote(value) + '"'; }

    /** The text of a quoted value that has been typed as far as {@code value}. */
    static String openQuote(String value) {
        return '"' + value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    /** Reads text that is exactly one quoted value, or returns null. */
    static String unquote(String text) {
        if (!text.startsWith("\"")) return null;
        var reader = new StringReader(text);
        try {
            String value = reader.readQuotedString();
            return reader.canRead() ? null : value;
        } catch (CommandSyntaxException notQuoted) {
            return null;
        }
    }

    /** Reads the value typed so far inside a quote, or returns null if no quoted value can start this way. */
    static String unquotePartial(String typed) {
        if (!typed.startsWith("\"")) return null;
        String value = unquote(typed);
        if (value == null) value = unquote(typed + '"');
        // A backslash at the cursor waits for the character it escapes.
        if (value == null && typed.endsWith("\\")) value = unquote(typed.substring(0, typed.length() - 1) + '"');
        return value;
    }

    @Override public ArgumentType<String> getNativeType() { return nativeType; }
}
