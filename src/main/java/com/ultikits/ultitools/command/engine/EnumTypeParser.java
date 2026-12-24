package com.ultikits.ultitools.command.engine;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import com.ultikits.ultitools.abstracts.command.CommandKeys;
import com.ultikits.ultitools.abstracts.command.parser.TypeParseException;
import com.ultikits.ultitools.abstracts.command.parser.TypeParser;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Text;
import org.bukkit.command.CommandSender;

/** Reads a constant name ignoring case. Used only when no parser serves the enum type. */
final class EnumTypeParser<E extends Enum<E>> implements TypeParser<E> {
    /** Keeps the refusal readable for large enums such as entity types. */
    static final int LISTED_VALUES = 20;

    private final Class<E> type;
    private final E[] constants;
    private final List<String> names;

    EnumTypeParser(Class<E> type) {
        this.type = type;
        constants = type.getEnumConstants();
        List<String> spellings = new ArrayList<>();
        for (E constant : constants) {
            // Constants that differ only in case keep the declared spelling, which always parses back.
            String lower = constant.name().toLowerCase(Locale.ROOT);
            spellings.add(find(lower) == constant ? lower : constant.name());
        }
        names = List.copyOf(spellings);
    }

    @Override public Class<E> getPrimaryType() { return type; }
    @Override public List<Class<?>> getSupportedTypes() { return List.of(type); }

    @Override public E parse(String value) {
        E constant = find(value);
        if (constant != null) return constant;
        String accepted = String.join(", ", names.subList(0, Math.min(names.size(), LISTED_VALUES)));
        throw TypeParseException.localized(Text.of(CommandKeys.INVALID_CHOICE, Arg.string("value", value),
                Arg.string("accepted", names.size() > LISTED_VALUES ? accepted + ", ..." : accepted)));
    }

    @Override public Collection<String> suggestions(CommandSender sender) { return names; }

    private E find(String value) {
        E match = null;
        for (E constant : constants) {
            if (constant.name().equals(value)) return constant;
            if (match == null && constant.name().equalsIgnoreCase(value)) match = constant;
        }
        return match;
    }
}
