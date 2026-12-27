package com.ultikits.ultitools.text.internal;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

/** Reads random operator texts token by token, straight from the rules and without MiniMessage, to check the product against. */
final class ConfigTextRules {
    private static final Map<String, String> COLOR_CODES = Map.of("&a", "green", "&C", "red", "§6", "gold", "&#00ff00", "#00ff00");
    private static final Map<String, String> FORMAT_CODES = Map.of("&l", "bold", "§o", "italic");
    /** Tags that enclose what follows, with what they add to it. */
    private static final Map<String, String> TAGS = Map.ofEntries(Map.entry("<bold>", "bold"), Map.entry("<b>", "bold"),
            Map.entry("<italic>", "italic"), Map.entry("<!b>", "!bold"), Map.entry("<bold:false>", "!bold"), Map.entry("<red>", "red"), Map.entry("<green>", "green"),
            Map.entry("<color:red>", "red"), Map.entry("<color:blue>", "blue"), Map.entry("<#0000ff>", "#0000ff"),
            Map.entry("<click:run_command:'/a {n} &c>'>", "click=run_command:/a {n} &c>"),
            Map.entry("<hover:show_text:'x'>", "hover=[x|-]"),
            Map.entry("<hover:show_text:'<?player> <?:0>'>", "hover=[<?player> <?:0>|-]"), Map.entry("<insert:q>", "insertion=q"),
            Map.entry("<font:a:b>", "font=a:b"), Map.entry("<key:k>", ""), Map.entry("<lang:l>", ""));
    private static final Map<String, String> TEXTS = Map.ofEntries(Map.entry("<br>", "\n"), Map.entry("<player>", "Steve"),
            Map.entry("{player}", "Steve"), Map.entry("{PLAYER}", "Steve"), Map.entry("\\<", "<"), Map.entry("\\\\", "\\"),
            Map.entry("§z", "z"));
    private static final List<String> PLAIN = List.of("x", "y ", "😀", "\\", "&", "&z", "{n", "{other}", "<", ">", "<vip>", "</vip>",
            "<click:open_file:/x>", "<selector:@a>", "<color:no>", "<?player>", "<?:0>", "</?>", "'");
    private static final List<String> ENDS = List.of("</bold>", "</b>", "</!b>", "</italic>", "</red>", "</green>", "</color>", "</color:red>",
            "</#0000ff>", "</click>", "</hover>", "</insert>", "</font>", "</key>", "</lang>", "</reset>");
    private static final List<String> RESETS = List.of("&r", "<reset>");
    static final List<String> TOKENS = Stream.of(COLOR_CODES.keySet(), FORMAT_CODES.keySet(), TAGS.keySet(), TEXTS.keySet(), PLAIN,
            ENDS, RESETS, List.of("&a", "&l", "x", "<bold>", "</bold>", "<red>", "</red>")).flatMap(tokens -> tokens.stream().sorted()).toList();
    /** Only what adds or ends a color or a format, for many layers of them in one text. */
    static final List<String> LAYERS = List.of("<b>", "<!b>", "<bold:false>", "<italic>", "<red>", "</b>", "</!b>", "</bold>", "</italic>",
            "</red>", "&l", "&l", "§o", "&a", "&C", "&r", "x", "x", "{player}");

    private final Deque<Scope> scopes = new ArrayDeque<>(List.of(new Scope("")));
    private final List<Scope> ended = new ArrayList<>();
    private final List<String[]> runs = new ArrayList<>();

    private static final class Scope {
        private final String tag;
        private final Set<String> formats = new TreeSet<>();
        private String color;

        private Scope(String tag) { this.tag = tag; }

        private String name() { return tag.isEmpty() ? "" : tag.substring(1, tag.length() - 1).split(":")[0]; }

        private boolean closedBy(String end) {
            String inner = end.substring(2, end.length() - 1);
            return inner.equals(name()) || tag.equals("<" + inner + ">");
        }
    }

    static void forEachRandomText(long seed, int count, List<String> from, BiConsumer<String, String> check) {
        Random random = new Random(seed);
        for (int i = 0; i < count; i++) {
            List<String> tokens = new ArrayList<>();
            for (int left = 1 + random.nextInt(14); left > 0; left--) {
                String token = from.get(random.nextInt(from.size()));
                if (readsAsTwoTokens(tokens.isEmpty() ? "" : tokens.getLast(), token)) { tokens.add(token); }
            }
            check.accept(String.join("", tokens), new ConfigTextRules().read(tokens));
        }
    }

    /** Whether the two tokens still mean the same next to each other; a quote or an open "<" reaches further and is kept last. */
    private static boolean readsAsTwoTokens(String before, String token) {
        return !(before.equals("\\") && (token.startsWith("<") || token.startsWith("\\")))
                && !(before.equals("&") && !token.startsWith("<") && !token.startsWith("&") && !token.startsWith("§"))
                && !(before.equals("<") && !token.startsWith("<")) && !(before.equals("{n") && !token.startsWith("<"));
    }

    private String read(List<String> tokens) {
        for (String token : tokens) {
            Scope top = scopes.peek();
            if (COLOR_CODES.containsKey(token)) {
                top.color = COLOR_CODES.get(token);
                top.formats.clear();
            } else if (FORMAT_CODES.containsKey(token)) {
                top.formats.add(FORMAT_CODES.get(token));
            } else if (RESETS.contains(token)) {
                scopes.stream().filter(scope -> !scope.tag.isEmpty()).forEach(ended::add);
                ended.add(new Scope("<reset>"));
                scopes.clear();
                scopes.push(new Scope(""));
            } else if (ENDS.contains(token)) {
                end(token);
            } else if (TAGS.containsKey(token)) {
                if (token.startsWith("<key") || token.startsWith("<lang")) {
                    show("{" + token.substring(1, token.length() - 1) + "}");
                }
                scopes.push(new Scope(token));
            } else {
                show(TEXTS.getOrDefault(token, token));
            }
        }
        return ComponentRuns.join(runs);
    }

    private void end(String token) {
        if (scopes.stream().anyMatch(scope -> scope.closedBy(token))) {
            while (!scopes.pop().closedBy(token)) { /* A tag left open inside ends with this one. */ }
            return;
        }
        Scope early = ended.stream().filter(scope -> scope.closedBy(token)).findFirst().orElse(null);
        if (early == null) {
            show(token);
        } else {
            ended.remove(early);
        }
    }

    private void show(String text) { runs.add(new String[] {text, style()}); }

    private String style() {
        List<String> parts = new ArrayList<>();
        scopes.stream().map(scope -> scope.color != null ? scope.color : added(scope, "red", "green", "blue", "#0000ff"))
                .filter(Objects::nonNull).findFirst().ifPresent(parts::add);
        for (String format : List.of("bold", "italic")) {
            if (has(format)) { parts.add(format); }
        }
        for (String event : List.of("click=", "hover=", "insertion=", "font=")) {
            scopes.stream().map(scope -> TAGS.getOrDefault(scope.tag, "")).filter(add -> add.startsWith(event)).findFirst().ifPresent(parts::add);
        }
        return parts.isEmpty() ? "-" : String.join(",", parts);
    }

    /** From the inside out: a code counts until a color, and the nearest tag for the format decides the rest. */
    private boolean has(String format) {
        boolean codes = true;
        for (Scope scope : scopes) {
            if (codes && scope.formats.contains(format)) { return true; }
            codes &= scope.color == null;
            String tag = added(scope, format, "!" + format);
            if (tag != null) { return tag.equals(format); }
        }
        return false;
    }

    private static String added(Scope scope, String... candidates) {
        String add = TAGS.getOrDefault(scope.tag, "");
        return List.of(candidates).contains(add) ? add : null;
    }
}
