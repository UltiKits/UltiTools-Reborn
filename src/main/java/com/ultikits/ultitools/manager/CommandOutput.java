package com.ultikits.ultitools.manager;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.TranslationArgument;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

/**
 * The lines one panel command printed, as plain text and, on request, in the {@code formatted} shape of
 * {@code command.result} (contract 2.4.0, capability {@code commands:formatted}).
 * <p>
 * Both versions come from {@link #plain(Component)}, the serializer that renders translations in the server's
 * language: the formatted one is the same text cut where the style changes, so line {@code i} of one always reads the
 * same as line {@code i} of the other. A component that cannot be taken apart that way keeps its text and loses its
 * style.
 */
final class CommandOutput {

    /** {@code command.result.data.formatted} segments per line in the contract. */
    private static final int MAX_SEGMENTS = 200;
    /** Hover text and click value maxLength in the contract. */
    private static final int MAX_EVENT_CHARS = 1000;
    /** The contract's pattern for the value of {@code open_url}. */
    private static final Pattern WEB_ADDRESS = Pattern.compile("https?://[^\\u0000-\\u0020\\u007F]+");
    private static final List<TextDecoration> DECORATIONS = List.of(TextDecoration.BOLD, TextDecoration.ITALIC,
            TextDecoration.UNDERLINED, TextDecoration.STRIKETHROUGH);
    /** Private-use characters that stand around an argument's number while a translation is rendered. */
    private static final char ARGUMENT_START = '\uE0F0';
    private static final char ARGUMENT_END = '\uE0F1';
    private static final Logger LOGGER = Logger.getLogger(CommandOutput.class.getName());
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private final List<Line> printed;
    private final SensitiveArguments sensitive;

    CommandOutput(List<Line> printed, SensitiveArguments sensitive) {
        this.printed = printed;
        this.sensitive = sensitive;
    }

    /** One printed line: where it stands in the plain text of the message it came in. */
    record Line(String text, Component message, int start) { }

    /** A piece of a message's plain text with one style, already in the contract's form, and where it ends there. */
    private record Run(String text, JsonObject style, int end) { }

    /** @return the message as plain text, translations in the server's language */
    static String plain(Component message) {
        return PlainTextComponentSerializer.plainText().serialize(message);
    }

    /** @return the lines of one message; empty for a message without text */
    static List<Line> split(Component message) {
        String text = plain(message);
        if (text.isEmpty()) {
            return Collections.emptyList();
        }
        List<Line> lines = new ArrayList<>();
        int start = 0;
        for (String line : text.split("\\r\\n|\\r|\\n")) {
            lines.add(new Line(line, message, start));
            start += line.length();
            start += text.startsWith("\r\n", start) ? 2 : 1;
        }
        return lines;
    }

    /** @return every printed line as plain text, without the arguments of a sensitive command */
    List<String> lines() {
        List<String> lines = new ArrayList<>(printed.size());
        for (Line line : printed) {
            lines.add(sensitive.redact(line.text()));
        }
        return lines;
    }

    /**
     * Builds the formatted version of the first lines.
     *
     * @param shown    the plain lines being sent: the first of {@link #lines()}, each possibly cut at its end
     * @param maxBytes the most its JSON may take in UTF-8
     * @return one list of segments per line, or {@code null} when the lines do not fit the limits of the contract
     */
    JsonArray formatted(List<String> shown, int maxBytes) {
        JsonArray lines = new JsonArray();
        Component message = null;
        List<Run> runs = List.of();
        int first = 0;
        long bytes = 2; // the enclosing brackets
        for (int i = 0; i < shown.size(); i++) {
            Line line = printed.get(i);
            if (line.message() != message) {
                message = line.message();
                runs = runs(message);
                first = 0;
            }
            // The lines of a message come in order, so what ended before this one is never needed again.
            while (first < runs.size() - 1 && runs.get(first).end() <= line.start()) {
                first++;
            }
            JsonArray segments = segments(line, runs, first, shown.get(i).length());
            if (segments == null) {
                return null;
            }
            bytes += GSON.toJson(segments).getBytes(StandardCharsets.UTF_8).length + (i > 0 ? 1 : 0);
            if (bytes > maxBytes) {
                return null;
            }
            lines.add(segments);
        }
        return lines;
    }

    /**
     * The segments of one line, up to {@code length} characters; {@code null} when there are too many.
     *
     * @param first the first of {@code runs} that reaches into the line
     */
    private JsonArray segments(Line line, List<Run> runs, int first, int length) {
        String text = line.text();
        List<int[]> hidden = sensitive.find(text);
        JsonArray segments = new JsonArray();
        JsonObject style = null;
        StringBuilder joined = new StringBuilder();
        int left = length;
        int at = 0;
        for (int i = first; i < runs.size() && at < text.length(); i++) {
            Run run = runs.get(i);
            // The last piece takes whatever is left, so the segments always join to the plain line.
            int end = i == runs.size() - 1 ? text.length() : Math.min(run.end() - line.start(), text.length());
            if (end <= at) {
                continue;
            }
            if (splitsCharacter(text, end)) {
                end++;
            }
            String part = SensitiveArguments.masked(text, at, end, hidden);
            part = part.substring(0, Math.min(part.length(), left));
            at = end;
            left -= part.length();
            if (part.isEmpty()) {
                continue;
            }
            if (!run.style().equals(style)) {
                if (segments.size() == MAX_SEGMENTS) {
                    return null;
                }
                style = run.style();
                joined.setLength(0);
                segments.add(style.deepCopy());
            }
            joined.append(part);
            segments.get(segments.size() - 1).getAsJsonObject().addProperty("text", joined.toString());
        }
        return segments;
    }

    /** Whether a cut here would leave the two halves of one character on either side; UTF-8 cannot carry a half. */
    private static boolean splitsCharacter(String text, int cut) {
        return cut > 0 && cut < text.length() && Character.isHighSurrogate(text.charAt(cut - 1))
                && Character.isLowSurrogate(text.charAt(cut));
    }

    /** Cuts a message into pieces of one style that join to its plain text. */
    private List<Run> runs(Component message) {
        String text = plain(message);
        try {
            List<Run> runs = styledRuns(message);
            StringBuilder joined = new StringBuilder(text.length());
            runs.forEach(run -> joined.append(run.text()));
            if (joined.toString().equals(text)) {
                return runs;
            }
        } catch (RuntimeException unusual) {
            LOGGER.log(Level.FINE, "UltiCloud: a command reply is sent without its style.", unusual);
        }
        return List.of(new Run(text, new JsonObject(), text.length()));
    }

    private List<Run> styledRuns(Component message) {
        List<Run> runs = new ArrayList<>();
        int end = 0;
        Deque<Styled> pending = new ArrayDeque<>();
        pending.push(new Styled(message, Style.empty()));
        while (!pending.isEmpty()) {
            Styled next = pending.pop();
            Style style = next.inherited().merge(next.component().style());
            List<Styled> inside = new ArrayList<>();
            String own = open(next.component().children(List.of()), style, inside);
            if (!own.isEmpty()) {
                end += own.length();
                runs.add(new Run(own, style(style), end));
            }
            for (Component child : next.component().children()) {
                inside.add(new Styled(child, style));
            }
            for (int i = inside.size() - 1; i >= 0; i--) {
                pending.push(inside.get(i));
            }
        }
        return runs;
    }

    /** A component still to be read and the style around it. */
    private record Styled(Component component, Style inherited) { }

    /**
     * Reads one component without its children. The arguments of a translation have styles of their own, so such a
     * component is rendered with numbered marks in their place and handed back in pieces.
     *
     * @return the component's own text; empty when the text was added to {@code inside} instead
     */
    private static String open(Component component, Style style, List<Styled> inside) {
        if (!(component instanceof TranslatableComponent translation) || translation.arguments().isEmpty()) {
            return plain(component);
        }
        List<TranslationArgument> arguments = translation.arguments();
        List<Component> marks = new ArrayList<>(arguments.size());
        for (int i = 0; i < arguments.size(); i++) {
            marks.add(Component.text(ARGUMENT_START + Integer.toString(i) + ARGUMENT_END));
        }
        String rendered = plain(translation.arguments(marks));
        int at = 0;
        for (int mark = rendered.indexOf(ARGUMENT_START); mark >= 0; mark = rendered.indexOf(ARGUMENT_START, at)) {
            int end = rendered.indexOf(ARGUMENT_END, mark);
            inside.add(new Styled(Component.text(rendered.substring(at, mark)), style));
            inside.add(new Styled(arguments.get(Integer.parseInt(rendered.substring(mark + 1, end))).asComponent(),
                    style));
            at = end + 1;
        }
        inside.add(new Styled(Component.text(rendered.substring(at)), style));
        return "";
    }

    /** The parts of a style the contract knows; what is not set is left out. */
    private JsonObject style(Style style) {
        JsonObject json = new JsonObject();
        if (style.color() != null) {
            // The library writes upper-case digits, which the contract refuses.
            json.addProperty("color", style.color().asHexString().toLowerCase(Locale.ROOT));
        }
        for (TextDecoration decoration : DECORATIONS) {
            if (style.hasDecoration(decoration)) {
                json.addProperty(decoration.toString(), true);
            }
        }
        String hover = style.hoverEvent() == null ? "" : sensitive.redact(hoverText(style.hoverEvent().value()));
        if (!hover.isEmpty()) {
            int end = Math.min(hover.length(), MAX_EVENT_CHARS);
            json.addProperty("hover", hover.substring(0, splitsCharacter(hover, end) ? end - 1 : end));
        }
        JsonObject click = click(style.clickEvent());
        if (click != null) {
            json.add("click", click);
        }
        return json;
    }

    /**
     * What a player reads when pointing at the text. The game draws the box of an item or an entity itself, from data
     * a console does not have; the plain text of a message never shows it either. What is certain is sent: the id
     * and count of an item, and the name, type and UUID the game lists for an entity.
     */
    private static String hoverText(Object value) {
        if (value instanceof Component text) {
            return plain(text);
        }
        if (value instanceof HoverEvent.ShowItem item) {
            return item.item().asString() + (item.count() > 1 ? " x" + item.count() : "");
        }
        if (value instanceof HoverEvent.ShowEntity entity) {
            return (entity.name() == null ? "" : plain(entity.name()) + "\n") + entity.type().asString() + "\n"
                    + entity.id();
        }
        return "";
    }

    /** The click action in the contract's form, or {@code null} for one the panel cannot or must not offer. */
    private JsonObject click(ClickEvent event) {
        if (event == null || !(event.payload() instanceof ClickEvent.Payload.Text payload)) {
            return null;
        }
        // Upper case before Adventure 5.
        String action = event.action().name().toLowerCase(Locale.ROOT);
        String value = sensitive.redact(payload.value());
        boolean offered = switch (action) {
            case "open_url" -> WEB_ADDRESS.matcher(value).matches();
            case "run_command", "suggest_command", "copy_to_clipboard" -> !value.isEmpty();
            default -> false;
        };
        if (!offered || value.length() > MAX_EVENT_CHARS) {
            return null;
        }
        JsonObject click = new JsonObject();
        click.addProperty("action", action);
        click.addProperty("value", value);
        return click;
    }
}
