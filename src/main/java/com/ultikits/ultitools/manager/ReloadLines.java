package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jetbrains.annotations.ApiStatus;

/** What a reload reports, in the language of the server. It remembers the texts for a reader with another language. */
@ApiStatus.Internal
public class ReloadLines extends ArrayList<String> {
    private static final long serialVersionUID = 1L;
    private final transient Map<String, Text> texts = new HashMap<>();

    /** Adds a framework message and returns it in the language of the server. */
    public String say(MessageKey key, Arg... args) { return say(FrameworkMessages.plain(key, args), Text.of(key, args)); }

    String say(String line, Text text) {
        texts.put(line, text);
        add(line);
        return line;
    }

    /** Adds the lines of another list together with their texts. */
    public void append(List<String> lines) {
        if (lines instanceof ReloadLines other) { texts.putAll(other.texts); }
        addAll(lines);
    }

    /** Returns the lines of a list for any reader. Lines without a known text stay as they are. */
    public static List<Text> texts(List<String> lines) {
        Map<String, Text> known = lines instanceof ReloadLines own ? own.texts : Map.of();
        return lines.stream().map(line -> known.getOrDefault(line, Text.plain(line))).toList();
    }
}
