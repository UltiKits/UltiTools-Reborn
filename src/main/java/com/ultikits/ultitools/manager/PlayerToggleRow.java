package com.ultikits.ultitools.manager;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * What one player chose, for the toggles of every owner. The id is the player's UUID. Rows outlive framework
 * versions: never rename, retype or reuse a column, and raise {@link #FORMAT} when a column is added or the
 * meaning of one changes. A server does not write rows of a newer format. Entries of owners that are not
 * loaded and values that this version does not know are kept as they are.
 */
@ApiStatus.Internal
@Getter
@EqualsAndHashCode(callSuper = true)
@Table(PlayerToggleRow.TABLE)
public class PlayerToggleRow extends BaseDataEntity<String> {
    static final String TABLE = "ultitools_player_toggles";
    /** Format 1: {@code choices} is one flat JSON object from a toggle's full id to {@code "on"} or {@code "off"}. */
    static final int FORMAT = 1;

    private static final long serialVersionUID = 1L;
    private static final JsonPrimitive ON = new JsonPrimitive("on");
    private static final JsonPrimitive OFF = new JsonPrimitive("off");

    @Column(value = "format", type = "INT")
    private int format = FORMAT;
    @Column(value = "choices", type = "MEDIUMTEXT")
    private String choices = "{}";

    /** Parsed once per copy, because toggles are asked far more often than rows are read. */
    @Getter(AccessLevel.NONE)
    private transient volatile @Nullable Content content;

    private record Content(JsonObject entries, @Nullable String problem) { }

    /** One player's stored answer to one toggle. */
    record Choice(@Nullable Boolean on, @Nullable String problem) {
        static final Choice NONE = new Choice(null, null);
    }

    /** Why this version cannot use the row, or {@code null}. */
    @Nullable String problem() { return content().problem; }

    Choice choice(String toggle) {
        Content known = content();
        if (known.problem != null) { return new Choice(null, known.problem); }
        JsonElement value = known.entries.get(toggle);
        if (value == null) { return Choice.NONE; }
        if (value.equals(ON) || value.equals(OFF)) { return new Choice(value.equals(ON), null); }
        return new Choice(null, "its value of " + toggle + " is " + value + ", which this version does not know");
    }

    /**
     * Replaces one entry and keeps the text of all others.
     *
     * @return whether anything changed
     * @throws IllegalArgumentException if this version cannot read the row
     */
    boolean choose(String toggle, boolean on) {
        Content known = content();
        if (known.problem != null) { throw new IllegalArgumentException(known.problem); }
        JsonPrimitive value = on ? ON : OFF;
        if (value.equals(known.entries.get(toggle))) { return false; }
        known.entries.add(toggle, value);
        choices = known.entries.toString();
        return true;
    }

    private Content content() {
        Content known = content;
        if (known == null) {
            known = parse();
            content = known;
        }
        return known;
    }

    private Content parse() {
        if (format != FORMAT) {
            return new Content(new JsonObject(), "its format is " + format + " and this version reads " + FORMAT);
        }
        try {
            if (choices != null && JsonParser.parseString(choices) instanceof JsonObject entries) {
                return new Content(entries, null);
            }
        } catch (JsonParseException damaged) {
            return new Content(new JsonObject(), "its choices are not valid JSON");
        }
        return new Content(new JsonObject(), "its choices are not a JSON object");
    }
}
