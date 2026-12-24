package com.ultikits.ultitools.command.engine;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.parser.TypeParser;
import com.ultikits.ultitools.abstracts.command.parser.TypeParserRegistry;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.context.SimpleContainer;
import org.jetbrains.annotations.Nullable;

/**
 * Parser lookup for one command owner: the owner's own beans, then the server-wide registry, first
 * for the exact type and then for a supertype, and last the built-in {@code Duration} syntax or the
 * constants of an enum type. Only the owner's compiled commands reference it, so its parsers are
 * released with those commands.
 */
record CommandParsers(List<TypeParser<?>> own) {
    static final CommandParsers SHARED = new CommandParsers(List.of());

    static CommandParsers of(Object owner) {
        SimpleContainer context = owner instanceof UltiToolsPlugin module ? module.getContext()
                : owner instanceof ExternalPluginAdapter adapter ? adapter.getContext() : null;
        if (context == null) return SHARED;
        Set<TypeParser<?>> beans = Collections.newSetFromMap(new IdentityHashMap<>());
        // A test stand-in counts: like any dependency lookup, the owner's commands read its parser.
        for (String name : context.getBeanNamesForType(TypeParser.class)) {
            if (context.getBean(name, Object.class) instanceof TypeParser<?> parser) beans.add(parser);
        }
        List<TypeParser<?>> ordered = new ArrayList<>(beans);
        ordered.sort(Comparator.<TypeParser<?>>comparingInt(TypeParser::getPriority).reversed()
                .thenComparing(parser -> parser.getClass().getName()));
        return new CommandParsers(List.copyOf(ordered));
    }

    @Nullable TypeParser<?> find(Class<?> type) {
        for (TypeParser<?> parser : own) {
            if (parser.getSupportedTypes().contains(type)) return parser;
        }
        TypeParser<?> shared = TypeParserRegistry.getInstance().getParser(type);
        // A parser for the declared type comes before the owner's parser for one of its supertypes.
        if (shared != null && shared.getSupportedTypes().contains(type)) return shared;
        for (TypeParser<?> parser : own) {
            if (parser.supports(type)) return parser;
        }
        return shared != null ? shared : builtIn(type);
    }

    /** What the framework reads itself when no parser serves the type. */
    private static @Nullable TypeParser<?> builtIn(Class<?> type) {
        if (type.equals(Duration.class)) return DurationTypeParser.INSTANCE;
        return type.isEnum() ? constants(type) : null;
    }

    @SuppressWarnings({"unchecked", "rawtypes"}) // Class#isEnum guarantees the bound.
    private static TypeParser<?> constants(Class<?> type) { return new EnumTypeParser(type); }
}
