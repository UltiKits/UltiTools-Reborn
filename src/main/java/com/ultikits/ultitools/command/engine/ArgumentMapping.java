package com.ultikits.ultitools.command.engine;

import com.ultikits.ultitools.exceptions.ErrorCode;

import java.lang.reflect.Array;
import com.mojang.brigadier.StringReader;
import java.util.ArrayList;
import java.util.regex.Pattern;
import org.bukkit.World;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.ultikits.ultitools.abstracts.command.parser.TypeParser;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.argument.CustomArgumentType;

/** One declared Java parameter and its node's parse/result representation. */
record ArgumentMapping(Class<?> javaType, boolean greedy, ArgumentType<?> type, NativeArgumentTypes nativeTypes,
        ArgumentType<?> elementSyntax, TypeParser<?> parser) {
    // Preserve token boundaries through parsing. Only an admitted invocation may look up profiles.
    record PlayerName(String name) { }

    private static final Pattern STRING_SEPARATOR = Pattern.compile("\\s+");

    static ArgumentMapping of(Class<?> type, boolean greedy, boolean raw, NativeArgumentTypes nativeTypes,
            CommandParsers parsers) {
        if (greedy) {
            if (!type.isArray() && !type.equals(String.class)) {
                throw new CommandCompilationException(ErrorCode.COMMAND_GREEDY_TYPE_INVALID,
                        "Java type " + type.getName() + ": greedy parameter type must be String or an array");
            }
            ArgumentType<?> syntax = type.isArray() ? single(type.getComponentType(), false, nativeTypes, parsers) : null;
            TypeParser<?> parser = parser(syntax);
            // Only read token boundaries. Custom conversions belong to execution.
            if (syntax instanceof TypeParserArgumentType<?> custom) syntax = custom.tokenType();
            return new ArgumentMapping(type, true, StringArgumentType.greedyString(), nativeTypes, syntax, parser);
        }
        ArgumentType<?> single = single(type, raw, nativeTypes, parsers);
        return new ArgumentMapping(type, false, single, nativeTypes, null, parser(single));
    }

    /** A loaded world's name or key. Reported and diagnosed like any other parsed token. */
    static ArgumentMapping worldByName(boolean raw, NativeArgumentTypes nativeTypes) {
        var parser = new WorldNameParser(raw);
        return new ArgumentMapping(World.class, false, new TypeParserArgumentType<>(parser, tokenType(raw)),
                nativeTypes, null, parser);
    }

    private static TypeParser<?> parser(ArgumentType<?> type) {
        return type instanceof TypeParserArgumentType<?> custom ? custom.parser() : null;
    }

    private static ArgumentType<?> single(Class<?> type, boolean raw, NativeArgumentTypes nativeTypes,
            CommandParsers parsers) {
        if (type.equals(String.class)) return tokenType(raw);
        ArgumentType<?> numeric = numeric(type);
        if (numeric != null) return numeric;
        ArgumentType<?> narrow = narrowPrimitive(type);
        if (narrow != null) return narrow;
        try { return nativeTypes.type(type); }
        catch (CommandCompilationException absent) {
            var parser = parsers.find(type);
            if (parser == null) throw absent;
            return new TypeParserArgumentType<>(parser, tokenType(raw));
        }
    }

    private static CustomArgumentType<String, String> tokenType(boolean raw) {
        return raw ? RawArgumentType.WORD : new TokenArgumentType();
    }

    ArgumentType<?> typeForNode(boolean terminal) {
        if (!terminal) return type;
        // World keys contain ':', which the client's quotable string would mark red.
        var token = raw() ? RawArgumentType.TERMINAL : worldByName() ? TokenArgumentType.TERMINAL : null;
        if (token == null) return type;
        return type instanceof TypeParserArgumentType<?> custom ? custom.withTokenType(token) : token;
    }

    boolean worldByName() {
        return type instanceof TypeParserArgumentType<?> custom && custom.parser() instanceof WorldNameParser;
    }

    private static ArgumentType<?> numeric(Class<?> type) {
        if (type.equals(int.class) || type.equals(Integer.class)) return IntegerArgumentType.integer();
        if (type.equals(long.class) || type.equals(Long.class)) return LongArgumentType.longArg();
        if (type.equals(double.class) || type.equals(Double.class)) return DoubleArgumentType.doubleArg();
        if (type.equals(float.class) || type.equals(Float.class)) return FloatArgumentType.floatArg();
        return null;
    }

    private static ArgumentType<?> narrowPrimitive(Class<?> type) {
        if (type.equals(boolean.class) || type.equals(Boolean.class)) return BoolArgumentType.bool();
        if (type.equals(short.class) || type.equals(Short.class)) return IntegerArgumentType.integer(Short.MIN_VALUE, Short.MAX_VALUE);
        if (type.equals(byte.class) || type.equals(Byte.class)) return IntegerArgumentType.integer(Byte.MIN_VALUE, Byte.MAX_VALUE);
        return null;
    }

    int completionOffset(String text, CommandSourceStack source) {
        if (elementSyntax == null) return 0;
        Class<?> element = javaType.getComponentType();
        if (element.equals(String.class)) {
            var separators = STRING_SEPARATOR.matcher(text);
            int start = 0;
            while (separators.find()) start = separators.end();
            return start;
        }

        StringReader reader = new StringReader(text);
        reader.skipWhitespace();
        while (reader.canRead()) {
            int start = reader.getCursor();
            try {
                elementSyntax.parse(reader, source);
            } catch (CommandSyntaxException incomplete) {
                return start;
            }
            if (!reader.canRead() || reader.getCursor() == start) return start;
            reader.skipWhitespace();
        }
        return reader.getCursor();
    }

    Object value(CommandContext<CommandSourceStack> context, String name, boolean empty)
            throws CommandSyntaxException {
        Object raw = empty ? "" : context.getArgument(name, Object.class);
        if (!greedy) return narrow(javaType, nativeTypes.resolve(javaType, raw, context.getSource()));
        String text = (String) raw;
        if (javaType.equals(String.class)) return text;
        Class<?> element = javaType.getComponentType();
        if (element.equals(String.class)) return text.isBlank() ? new String[0] : STRING_SEPARATOR.split(text.trim());
        ArgumentType<?> elementType = parser == null ? elementSyntax : new TypeParserArgumentType<>(parser, new TokenArgumentType());
        var values = new ArrayList<Object>();
        StringReader reader = new StringReader(text);
        reader.skipWhitespace();
        while (reader.canRead()) {
            int start = reader.getCursor();
            Object parsed = elementType.parse(reader, context.getSource());
            if (reader.getCursor() == start) throw CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownArgument().createWithContext(reader);
            values.add(narrow(element, nativeTypes.resolve(element, parsed, context.getSource())));
            reader.skipWhitespace();
        }
        if (elementSyntax instanceof OfflinePlayerArgumentType) return values.toArray(PlayerName[]::new);
        Object result = Array.newInstance(element, values.size());
        for (int i = 0; i < values.size(); i++) Array.set(result, i, values.get(i));
        return result;
    }

    private static Object narrow(Class<?> type, Object value) {
        if (type.equals(short.class) || type.equals(Short.class)) return ((Number) value).shortValue();
        if (type.equals(byte.class) || type.equals(Byte.class)) return ((Number) value).byteValue();
        return value;
    }

    boolean raw() { return raw(type); }

    static boolean raw(ArgumentType<?> type) {
        return type instanceof RawArgumentType
                || type instanceof TypeParserArgumentType<?> parser && parser.tokenType() instanceof RawArgumentType;
    }

    /** Whether the player can put quotes around this argument to include spaces. */
    boolean quotable() {
        return !greedy && (type instanceof TokenArgumentType
                || type instanceof TypeParserArgumentType<?> parser && parser.tokenType() instanceof TokenArgumentType);
    }

    String signature() {
        return javaType.getName() + (greedy ? ":greedy" : ":" + type.getClass().getName()) + (raw() ? ":raw" : "");
    }
}
