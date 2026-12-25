package com.ultikits.ultitools.command.engine;

import com.mojang.brigadier.LiteralMessage;
import com.mojang.brigadier.Message;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.ultikits.ultitools.abstracts.command.CommandKeys;
import com.ultikits.ultitools.abstracts.command.parser.TypeParser;
import com.ultikits.ultitools.abstracts.command.parser.TypeParseException;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Text;
import io.papermc.paper.command.brigadier.argument.CustomArgumentType;

/** Adapts a module's registered parser without a second string-dispatch implementation. */
final class TypeParserArgumentType<T> implements CustomArgumentType<T, String> {
    private final TypeParser<T> parser;
    private final CustomArgumentType<String, String> tokenType;

    TypeParserArgumentType(TypeParser<T> parser, CustomArgumentType<String, String> tokenType) {
        this.parser = parser;
        this.tokenType = tokenType;
    }

    TypeParser<T> parser() { return parser; }

    CustomArgumentType<String, String> tokenType() { return tokenType; }

    TypeParserArgumentType<T> withTokenType(CustomArgumentType<String, String> tokenType) {
        return new TypeParserArgumentType<>(parser, tokenType);
    }

    @Override public T parse(StringReader reader) throws CommandSyntaxException {
        String value = tokenType.parse(reader);
        try {
            T result = parser.parse(value);
            // TypeParser allows null for a failure; Brigadier and optional parameters do not accept it as a value.
            if (result == null) {
                throw TypeParseException.localized(Text.of(CommandKeys.ARGUMENT_INVALID, Arg.string("value", value)));
            }
            return result;
        } catch (WorldNameParser.UnknownWorld error) {
            throw new ParserFailure(error.reply()).createWithContext(reader);
        } catch (DurationTypeParser.Rejected error) {
            throw new ParserFailure(error.reply()).createWithContext(reader);
        } catch (TypeParseException error) {
            Message message = error.getText() == null ? new LiteralMessage(error.getMessage())
                    : new LocalizedMessage(error.getText(), error.getMessage());
            throw new ParserFailure(message).createWithContext(reader);
        }
    }
    @Override public ArgumentType<String> getNativeType() { return tokenType.getNativeType(); }

    /** Keeps module parser failures identifiable when a greedy array resolves its elements. */
    static final class ParserFailure extends SimpleCommandExceptionType {
        ParserFailure(String message) { this(new LiteralMessage(message)); }
        ParserFailure(Message message) { super(message); }
    }

    /** Carries deferred text through Brigadier until the reply knows its recipient. */
    record LocalizedMessage(Text text, String plain) implements Message {
        @Override public String getString() { return plain; }
    }
}
