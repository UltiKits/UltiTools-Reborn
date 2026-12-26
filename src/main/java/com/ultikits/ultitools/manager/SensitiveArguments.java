package com.ultikits.ultitools.manager;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Replaces the arguments of one registered sensitive command with {@code ***} wherever its output repeats them.
 * <p>
 * Arguments are found as they were typed, also without surrounding quotes. An argument of one or two characters also
 * occurs inside ordinary words, where replacing just those characters would let a reader guess them from the rest of
 * the word; the whole word is replaced instead. The server's syntax errors quote only the last ten characters before
 * the error, so the end of an argument is recognized in front of {@value #ERROR_POINTER} as well. Text that another
 * plugin changed, for example to upper case, is not recognized.
 */
final class SensitiveArguments {

    private static final String MASK = "***";
    private static final String ERROR_POINTER = "<--[HERE]";
    /** Up to this many characters, the whole word around an argument is replaced. */
    private static final int SHORT_ARGUMENT = 2;

    /** The quotes and invisible characters around an argument, which a command may leave out. */
    private static final Pattern EDGES = Pattern.compile("^[\"'`\\p{Z}\\p{C}]+|[\"'`\\p{Z}\\p{C}]+$");

    /** For a command with nothing to hide. */
    static final SensitiveArguments NONE = new SensitiveArguments("", 0);

    private final String commandLine;
    /** Where the arguments start in {@link #commandLine}. */
    private final int argumentsStart;
    private final Set<String> arguments = new LinkedHashSet<>();

    /**
     * @param commandLine    the command line as dispatched
     * @param argumentsStart where the text after the registered command's name starts
     */
    SensitiveArguments(String commandLine, int argumentsStart) {
        this.commandLine = commandLine;
        this.argumentsStart = argumentsStart;
        for (String argument : commandLine.substring(argumentsStart).split(" ")) {
            String bare = EDGES.matcher(argument).replaceAll("");
            if (!bare.isEmpty()) {
                arguments.add(argument);
                arguments.add(bare);
            }
        }
    }

    /** @return the text with every argument replaced, or the text itself when it repeats none */
    String redact(String text) {
        List<int[]> hidden = find(text);
        return hidden.isEmpty() ? text : masked(text, 0, text.length(), hidden);
    }

    /** @return the {@code [start, end)} parts of the text to hide, in order and with a gap between any two */
    List<int[]> find(String text) {
        List<int[]> found = new ArrayList<>();
        for (String argument : arguments) {
            boolean wholeWord = argument.codePointCount(0, argument.length()) <= SHORT_ARGUMENT;
            int from = 0;
            for (int at = text.indexOf(argument); at >= 0; at = text.indexOf(argument, from)) {
                int start = wholeWord ? wordStart(text, at) : at;
                int end = wholeWord ? wordEnd(text, at + argument.length()) : at + argument.length();
                found.add(new int[]{start, end});
                // The next match that reaches past this one: an argument may overlap itself.
                from = Math.max(at, end - argument.length()) + 1;
            }
        }
        if (!arguments.isEmpty()) {
            findQuotedByServer(text, found);
        }
        found.sort(Comparator.comparingInt(part -> part[0]));
        List<int[]> merged = new ArrayList<>();
        for (int[] part : found) {
            int[] last = merged.isEmpty() ? null : merged.get(merged.size() - 1);
            if (last != null && part[0] <= last[1]) {
                last[1] = Math.max(last[1], part[1]);
            } else {
                merged.add(part);
            }
        }
        return merged;
    }

    /**
     * The part {@code [from, to)} of the text with the hidden parts replaced. A hidden part is replaced where it
     * starts, so consecutive parts of a text join to the replaced whole.
     */
    static String masked(String text, int from, int to, List<int[]> hidden) {
        StringBuilder shown = new StringBuilder(to - from);
        int at = from;
        for (int[] part : hidden) {
            if (part[1] <= at || part[0] >= to) {
                continue;
            }
            if (part[0] >= at) {
                shown.append(text, at, part[0]).append(MASK);
            }
            at = Math.min(part[1], to);
        }
        return shown.append(text, at, to).toString();
    }

    /** Finds the arguments, or their visible end, in the piece of the command line that a syntax error quotes. */
    private void findQuotedByServer(String text, List<int[]> found) {
        for (int at = text.indexOf(ERROR_POINTER); at >= 0; at = text.indexOf(ERROR_POINTER, at + 1)) {
            int longest = 0;
            for (int end = argumentsStart + 1; end <= commandLine.length(); end++) {
                int same = 0;
                while (same < at && same < end - argumentsStart
                        && text.charAt(at - 1 - same) == commandLine.charAt(end - 1 - same)) {
                    same++;
                }
                longest = Math.max(longest, same);
            }
            while (longest > 0 && text.charAt(at - longest) == ' ') {
                longest--;
            }
            if (longest > 0) {
                found.add(new int[]{at - longest, at});
            }
        }
    }

    private static int wordStart(String text, int from) {
        int start = from;
        while (start > 0 && Character.isLetterOrDigit(text.codePointBefore(start))) {
            start -= Character.charCount(text.codePointBefore(start));
        }
        return start;
    }

    private static int wordEnd(String text, int from) {
        int end = from;
        while (end < text.length() && Character.isLetterOrDigit(text.codePointAt(end))) {
            end += Character.charCount(text.codePointAt(end));
        }
        return end;
    }
}
