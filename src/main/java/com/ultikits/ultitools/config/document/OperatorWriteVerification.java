package com.ultikits.ultitools.config.document;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.comments.CommentType;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.events.CommentEvent;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;
import org.yaml.snakeyaml.nodes.Tag;
import org.yaml.snakeyaml.reader.UnicodeReader;
import org.yaml.snakeyaml.representer.Representer;

final class OperatorWriteVerification {

    private static final String COMMENT_NOT_LOCATED = "the comment of a key this write owns cannot be located in the file";

    private final Consumer<OperatorFileWriter.Step> fault;

    OperatorWriteVerification(Consumer<OperatorFileWriter.Step> fault) {
        this.fault = fault;
    }

    /** The owned paths the edit actually changed: values (inserted, set or removed) and comments. */
    static final class Changes {

        final List<List<String>> values = new ArrayList<>();
        final List<List<String>> comments = new ArrayList<>();

        static Changes of(ConfigDocument original, ConfigDocument candidate, OwnedPaths owned) {
            Changes changes = new Changes();
            for (List<String> path : owned.values()) {
                if (original.contains(path) != candidate.contains(path)
                        || !PlainData.plainEquals(original.get(path), candidate.get(path))) {
                    changes.values.add(path);
                }
            }
            for (List<String> path : owned.comments()) {
                if (candidate.contains(path) && !original.blockComment(path).equals(candidate.blockComment(path))) {
                    changes.comments.add(path);
                }
            }
            return changes;
        }

        boolean isEmpty() {
            return values.isEmpty() && comments.isEmpty();
        }
    }

    /**
     * The sections an insert finds empty (#620, #610 item 2). For every value path the edit inserts, the nearest key
     * above it that the file already holds is its section. When the write does not own that section and the file holds
     * it with no value:
     * <ul>
     *   <li><b>left with no value</b> - a block key followed on its line by the colon and nothing else, a comment
     *       allowed ({@code messages:}, {@code messages:   # note}), the shape deleting every child leaves - the section
     *       is <em>expanded</em>: the write owns that one line, its value may become a mapping holding only the inserted
     *       keys, and {@link #markExpandedSection} keeps the operator's key text, comment and line terminator on it
     *       (owned-span rule revision 3, maintainer decision 2026-10-06: deleting every child is most likely accidental,
     *       so the framework keeps the section complete);</li>
     *   <li><b>written as an explicit empty value</b> - {@code ~}, {@code null}, {@code !!null} or {@code {}} on a block
     *       key - the operator's own value, never reinterpreted as "left empty": the write is refused before rendering
     *       (it was refused before as well, by the checks below, with reasons that did not say what to change) with a
     *       reason that names the section and its line, never its value, and says what the operator can change.</li>
     * </ul>
     * Any other section - a flow collection holding the key, an explicit {@code ?} key, a scalar - is not owned and is
     * left to the existing checks, which refuse a change to it.
     */
    static final class EmptySections {

        static final EmptySections NONE = new EmptySections();
        /** The rest of a section line after its key, terminator removed, when the key was left with no value. */
        private static final Pattern NO_VALUE = Pattern.compile("[ \t]*:(?:[ \t]*|[ \t]+#.*)");

        final List<List<String>> expanded = new ArrayList<>();
        String refusal;

        @SuppressWarnings("PMD.NPathComplexity") // Each inserted path is classified on its own; every exit is one shape's verdict.
        static EmptySections of(String text, ConfigDocument original, ConfigDocument candidate, Changes changes) {
            EmptySections result = new EmptySections();
            Node tree = null;
            List<String> lines = null;
            var positions = new ConfigDocumentNodes.KeyPositions(OperatorWriteVerification::identity);
            Set<List<String>> changed = new java.util.HashSet<>(changes.values);
            Set<List<String>> checked = new java.util.HashSet<>();
            for (List<String> path : changes.values) {
                if (original.contains(path) || !candidate.contains(path)) {
                    continue;
                }
                List<String> section = nearestHeldAncestor(original, path);
                if (section == null || !checked.add(section) || ownedAbove(changed, section)) {
                    continue;
                }
                Object value = original.valueAt(section);
                boolean emptyMapping = value instanceof Map && ((Map<?, ?>) value).isEmpty();
                if (value != null && !emptyMapping) {
                    continue;
                }
                if (lines == null) {
                    tree = compose(text);
                    lines = lines(text);
                }
                NodeTuple tuple = tree == null ? null : find(tree, section, positions);
                if (tuple == null || !onBlockKeyLine(tuple, lines, hasByteOrderMark(text))) {
                    continue;
                }
                if (value == null && ConfigDocument.writtenWithNoValue(tuple.getValueNode())) {
                    // No value written (the one shared predicate, gate-1 F1): expanded when its line holds nothing after
                    // the colon but a comment; any other layout is left to the checks below.
                    if (endsAfterColon(tuple, lines, hasByteOrderMark(text))) {
                        result.expanded.add(section);
                    }
                } else if (value == null && tuple.getValueNode() instanceof ScalarNode
                        || emptyMapping && isFlow(tuple.getValueNode())) {
                    // #610 item 2: the operator's own empty value; say what to change, never the value (wording rule,
                    // revision 0, plan 17-75).
                    result.refusal = "the section " + OperatorFileWriter.redacted(section) + " (line "
                            + (tuple.getKeyNode().getStartMark().getLine() + 1) + ") is written as an explicit empty value,"
                            + " which the framework does not change; to have keys added below it, delete that value so the"
                            + " line ends after the colon, or add the keys by hand";
                    return result;
                }
            }
            return result;
        }

        private static List<String> nearestHeldAncestor(ConfigDocument original, List<String> path) {
            for (int k = path.size() - 1; k >= 1; k--) {
                if (original.contains(path.subList(0, k))) {
                    return path.subList(0, k);
                }
            }
            return null;
        }

        /** Whether a value path the write changes is the section itself or a key above it (its line is owned anyway). */
        private static boolean ownedAbove(Set<List<String>> changed, List<String> section) {
            for (int depth = 1; depth <= section.size(); depth++) {
                if (changed.contains(section.subList(0, depth))) {
                    return true;
                }
            }
            return false;
        }

        /** A single-line key starting its line (only indentation, or the byte-order mark, before it). */
        private static boolean onBlockKeyLine(NodeTuple tuple, List<String> lines, boolean byteOrderMark) {
            Node key = tuple.getKeyNode();
            int line = key.getStartMark().getLine();
            if (key.getEndMark().getLine() != line || line >= lines.size()) {
                return false;
            }
            int start = key.getStartMark().getColumn() + (line == 0 && byteOrderMark ? 1 : 0);
            String before = lines.get(line).substring(0, Math.min(start, lines.get(line).length()));
            return before.replace("﻿", "").trim().isEmpty();
        }

        /** Whether the section key's line holds nothing after the colon but spaces and, optionally, a comment. */
        private static boolean endsAfterColon(NodeTuple tuple, List<String> lines, boolean byteOrderMark) {
            Node key = tuple.getKeyNode();
            int line = key.getStartMark().getLine();
            String[] parts = sectionLineParts(lines.get(line), key, line == 0 && byteOrderMark);
            String text = lines.get(line);
            String rest = text.substring(parts[0].length(), text.length() - parts[2].length());
            return NO_VALUE.matcher(rest).matches();
        }
    }

    // ---------------------------------------------------------------------------------------------- checks

    private record Span(int start, int end) {
        List<String> commentsIn(Map<Integer, String> comments) {
            List<String> notes = new ArrayList<>();
            for (int line = start; line < end; line++) {
                if (comments.containsKey(line)) { notes.add(comments.get(line)); }
            }
            return notes;
        }
    }
    private record Patch(Span original, Span replacement) { }

    /**
     * Pair spans by key, never by line number across documents. The emitter can change the number
     * of lines even for a key we did not touch. Only borrow the edited spans from its output.
     * Where no patch can be safely extracted, leave the rendering to the normal refusal checks.
     * The result always goes through verify(), including a fresh parse and independent span check.
     */
    static String splice(String text, String rendered, ConfigDocument original, ConfigDocument candidate,
            Changes changes, OwnedPaths owned) {
        if (text.isEmpty() || !candidate.commentsWithin(owned, original)) { return rendered; }
        Node before = compose(text);
        Node after = compose(rendered);
        if (verifyDocumentLayout(text, rendered, original, candidate, before, after) != null) { return rendered; }
        Side left = new Side(original, before, lines(text));
        Side right = new Side(candidate, after, lines(rendered));
        ConfigDocument written = owned.hasCommentRanges() ? parseOrNull(rendered) : candidate;
        if (verifyCommentRanges(changes, owned, candidate, written) != null
                || markSpans(left, right, changes, owned, written) != null || compareUnowned(left, right) == null) {
            return rendered;
        }
        if (!preservesComments(text, rendered, left, right)) { return rendered; }
        return applyPatches(text, rendered, left, right);
    }

    // Rendering can move a note across a patch boundary. Taking just the emitted value would
    // then lose it or copy it twice. Compare actual YAML comments, ignoring hashes in strings.
    private static boolean preservesComments(String text, String rendered, Side left, Side right) {
        if (!text.contains("#") && !rendered.contains("#")) { return true; }
        var before = comments(text);
        var after = comments(rendered);
        if (!left.unownedComments(before).equals(right.unownedComments(after))) { return false; }
        for (var entry : left.values.entrySet()) {
            Span replacement = right.values.get(entry.getKey());
            if (replacement != null && !entry.getValue().commentsIn(before).equals(replacement.commentsIn(after))) {
                return false;
            }
        }
        return true;
    }

    private static Map<Integer, String> comments(String text) {
        Map<Integer, String> result = new LinkedHashMap<>();
        for (var event : new Yaml(ConfigDocument.loaderOptions()).parse(new StringReader(text))) {
            if (event instanceof CommentEvent note && note.getCommentType() != CommentType.BLANK_LINE) {
                result.put(note.getStartMark().getLine(), note.getValue());
            }
        }
        return result;
    }

    private static String applyPatches(String text, String rendered, Side left, Side right) {
        List<Patch> patches = new ArrayList<>();
        for (var entry : right.spans.entrySet()) {
            var key = entry.getKey();
            Span source = left.spans.remove(key);
            if (source == null) {
                int at = left.appendAt(key.path);
                if (at < 0) { return rendered; }
                source = new Span(at, at);
            }
            patches.add(new Patch(source, entry.getValue()));
        }
        for (Span removed : left.spans.values()) {
            patches.add(new Patch(removed, new Span(0, 0)));
        }
        patches.sort(java.util.Comparator.comparingInt((Patch p) -> p.original.start)
                .thenComparingInt(p -> p.original.end).thenComparingInt(p -> p.replacement.start));
        List<String> result = new ArrayList<>();
        int next = 0;
        for (Patch patch : patches) {
            if (patch.original.start < next) { return rendered; }
            result.addAll(left.lines.subList(next, patch.original.start));
            int old = patch.original.start;
            for (String line : right.lines.subList(patch.replacement.start, patch.replacement.end)) {
                if (old < patch.original.end) {
                    String prior = left.lines.get(old++);
                    line = line.substring(0, contentEnd(line)) + prior.substring(contentEnd(prior));
                }
                result.add(line);
            }
            next = patch.original.end;
        }
        result.addAll(left.lines.subList(next, left.lines.size()));
        return join(result, text);
    }

    private static int contentEnd(String line) {
        if (!endsWithLineBreak(line)) { return line.length(); }
        return line.length() - (line.endsWith("\r\n") ? 2 : 1);
    }

    /** Only an insertion/deletion at EOF may add/remove a separator on the preceding line. */
    private static String join(List<String> result, String text) {
        String separator = DocumentStyle.detect(text, null).lineBreak();
        StringBuilder output = new StringBuilder();
        for (int i = 0; i < result.size(); i++) {
            String line = result.get(i);
            boolean needsBreak = i + 1 < result.size() || endsWithLineBreak(text);
            if (needsBreak && !endsWithLineBreak(line)) {
                line += separator;
            } else if (!needsBreak && endsWithLineBreak(line)) {
                line = line.substring(0, contentEnd(line));
            }
            output.append(line);
        }
        return output.toString();
    }

    String verify(String text, String rendered, ConfigDocument original, ConfigDocument candidate,
            Changes changes, OwnedPaths owned, List<List<String>> expanded) {
        String failure = verifyValues(original, candidate, rendered, changes.values, expanded, false);
        if (failure != null) {
            return failure;
        }
        Node before = compose(text);
        Node after = compose(rendered);
        failure = verifyDocumentLayout(text, rendered, original, candidate, before, after);
        if (failure != null) {
            return failure;
        }
        Side left = new Side(original, before, lines(text));
        ConfigDocument written = owned.hasCommentRanges() ? parseOrNull(rendered) : candidate;
        failure = verifyCommentRanges(changes, owned, candidate, written);
        if (failure != null) {
            return failure;
        }
        Side right = new Side(candidate, after, lines(rendered));
        failure = markSpans(left, right, changes, owned, written);
        for (int i = 0; failure == null && i < expanded.size(); i++) {
            failure = markExpandedSection(left, right, expanded.get(i), hasByteOrderMark(text), hasByteOrderMark(rendered));
        }
        return failure != null ? failure : compareUnowned(left, right);
    }

    private static String verifyDocumentLayout(String text, String rendered, ConfigDocument original,
            ConfigDocument candidate, Node before, Node after) {
        // An empty document (a 0-byte, blank or comment-only file, or one the edit empties) has no node tree; it is
        // compared as an empty mapping (owned-span self-check revision 2, 17-65 review round 2 R2-02/R2-04).
        if (before == null && !original.toPlain().isEmpty() || after == null && !candidate.toPlain().isEmpty()) {
            return "the rendered text would not parse back";
        }
        // A 0-byte file has no last line, so it has no final line break to keep (same revision as above).
        if (hasByteOrderMark(text) != hasByteOrderMark(rendered)
                || !text.isEmpty() && endsWithLineBreak(text) != endsWithLineBreak(rendered)) {
            return "the file's layout would change (byte-order mark or final line break)";
        }
        return null;
    }

    private static String verifyCommentRanges(Changes changes, OwnedPaths owned, ConfigDocument candidate,
            ConfigDocument written) {
        if (written == null) { return COMMENT_NOT_LOCATED; }
        for (List<String> path : changes.comments) {
            if (owned.commentRanges(path) != null
                    && !candidate.blockCommentAsWritten(path).equals(written.blockCommentAsWritten(path))) {
                return COMMENT_NOT_LOCATED;
            }
        }
        return null;
    }

    /**
     * The owned span of an expanded section ({@link EmptySections}, #620): its key line on both sides and nothing else -
     * the inserted keys below it are marked as inserted values by {@link #markSpans}. On both sides that line may hold no
     * node of another path, and the rendered line must keep the operator's bytes of it: the text up to the end of the
     * key, the comment after the colon (without trailing spaces), and the line terminator. Only whitespace on the line may
     * change: a space before the colon, the spaces before the comment, and trailing spaces after the comment or at the end
     * of a line without one - every render of such a line writes {@code key: # comment} (gate-1 F2 of plan 17-75 stated
     * this exactly); a last line without a line break gains one, as check 3 allows.
     */
    private static String markExpandedSection(Side left, Side right, List<String> section, boolean leftBom, boolean rightBom) {
        NodeTuple before = find(left.tree, section, left.positions);
        NodeTuple after = find(right.tree, section, right.positions);
        if (before == null || after == null || !(after.getValueNode() instanceof MappingNode) || isFlow(after.getValueNode())) {
            return "a key this write owns cannot be located in the file";
        }
        int line = before.getKeyNode().getStartMark().getLine();
        int renderedLine = after.getKeyNode().getStartMark().getLine();
        String failure = left.markSectionLine(section, line);
        if (failure == null) {
            failure = right.markSectionLine(section, renderedLine);
        }
        if (failure != null) {
            return failure;
        }
        String[] was = sectionLineParts(left.lines.get(line), before.getKeyNode(), line == 0 && leftBom);
        String[] now = sectionLineParts(right.lines.get(renderedLine), after.getKeyNode(), renderedLine == 0 && rightBom);
        boolean sameEnd = was[2].equals(now[2]) || was[2].isEmpty() && line == left.lines.size() - 1 && isLineBreak(now[2]);
        return was[0].equals(now[0]) && was[1].equals(now[1]) && sameEnd ? null
                : "the section line of a key this write inserts would change beyond its key and comment (line " + (line + 1) + ")";
    }

    /**
     * A section line split into the text up to the end of its key, the comment after its colon ({@code ""} when none)
     * and its line terminator; {@code null} parts are never returned. The comment is everything from the first {@code #}
     * after the colon to the end of the line, without trailing spaces.
     */
    private static String[] sectionLineParts(String line, Node key, boolean byteOrderMark) {
        int end = line.length();
        while (end > 0 && "\r\n\u0085  ".indexOf(line.charAt(end - 1)) >= 0) {
            end--;
        }
        int keyEnd = Math.min(end, key.getEndMark().getColumn() + (byteOrderMark ? 1 : 0));
        String rest = line.substring(keyEnd, end);
        int hash = rest.indexOf('#');
        String comment = hash < 0 ? "" : rest.substring(hash).replaceAll("[ \t]+$", "");
        return new String[] {line.substring(0, keyEnd), comment, line.substring(end)};
    }

    /** Checks 2 and 5: marks every owned span on both sides, refusing a span that shares a line with an unowned key. */
    @SuppressWarnings("PMD.NPathComplexity") // Value and comment spans are marked on both sides, each refusal kept separate.
    private static String markSpans(Side left, Side right, Changes changes, OwnedPaths owned, ConfigDocument written) {
        for (List<String> path : changes.values) {
            boolean present = left.document.contains(path);
            boolean stays = right.document.contains(path);
            int itemComment = present && stays
                    ? left.document.retainedListItemCommentLine(path, right.document.get(path), left.lines) : -1;
            if (itemComment >= 0) {
                return layoutChanged(itemComment);
            }
            int[] comment = present && stays && changes.comments.contains(path) && owned.commentRanges(path) == null
                    ? ownedCommentLines(owned, left, right, path) : new int[] {0, 0};
            if (comment == null) {
                return COMMENT_NOT_LOCATED;
            }
            String failure = null;
            if (present) {
                failure = left.markValue(path, stays ? comment[0] : commentLineCount(left.document, path));
            }
            if (failure == null && stays) {
                // An inserted key may have needed new parent mappings; the outermost new one is the span.
                List<String> span = present ? path : topmostAbsentPrefix(left.document, path);
                failure = right.markValue(span, present ? comment[1] : commentLineCount(right.document, span));
            }
            if (failure != null) {
                return failure;
            }
        }
        for (List<String> path : changes.comments) {
            OwnedPaths.CommentRanges ranges = owned.commentRanges(path);
            if (ranges != null && left.document.contains(path)) {
                if (!left.markCommentRanges(left.document, path, ranges.before())
                        || !right.markCommentRanges(written, path, ranges.after())) {
                    return COMMENT_NOT_LOCATED;
                }
            } else if (!changes.values.contains(path)) {
                int[] comment = ownedCommentLines(owned, left, right, path);
                String failure = comment == null ? COMMENT_NOT_LOCATED : left.markComment(path, comment[0]);
                if (failure == null) {
                    failure = right.markComment(path, comment[1]);
                }
                if (failure != null) {
                    return failure;
                }
            }
        }
        return null;
    }

    /**
     * The owned comment lines directly above the key at {@code path}, before and after the edit: the whole comment,
     * or - for a framework comment run - the run's length in the file as read and the length of what replaced it.
     * The comment lines above a run are the same count on both sides and unowned, so check 3 requires them unchanged.
     *
     * @return {@code {before, after}}, or {@code null} when the run does not fit the comment on either side
     */
    private static int[] ownedCommentLines(OwnedPaths owned, Side left, Side right, List<String> path) {
        int before = commentLineCount(left.document, path);
        int after = commentLineCount(right.document, path);
        Integer run = owned.commentRun(path);
        if (run == null) {
            return new int[] {before, after};
        }
        int kept = before - run;
        return kept < 0 || after < kept ? null : new int[] {run, after - kept};
    }

    /** Check 3: the unowned lines of both sides are the same sequence, each line with its terminator. */
    private static String compareUnowned(Side left, Side right) {
        List<Integer> beforeKept = unowned(left.owned);
        List<Integer> afterKept = unowned(right.owned);
        for (int i = 0; i < Math.max(beforeKept.size(), afterKept.size()); i++) {
            if (i >= beforeKept.size() || i >= afterKept.size()
                    || !sameLine(left.lines, beforeKept.get(i), left.owned, right.lines, afterKept.get(i), right.owned)) {
                int line = i < beforeKept.size() ? beforeKept.get(i) : left.lines.size() - 1;
                return layoutChanged(line);
            }
        }
        return null;
    }

    private static String layoutChanged(int line) {
        return "the file's layout outside the keys this write owns would change (line " + (line + 1) + ")";
    }

    private record SpanKey(List<String> path, int part) { }

    /** One side of the comparison: its document, node tree, lines, nodes by line and owned-line marks. */

    private static final class Side {
        private final Map<SpanKey, Span> spans = new LinkedHashMap<>();
        // Exclude explicitly edited comment runs above keys from the value comparison.
        private final Map<List<String>, Span> values = new LinkedHashMap<>();
        private final ConfigDocument document;
        private final Node tree;
        private final ConfigDocumentNodes.KeyPositions positions =
                new ConfigDocumentNodes.KeyPositions(OperatorWriteVerification::identity);
        private final List<String> lines;
        private final boolean[] owned;
        private final Map<Integer, List<List<Object>>> nodes;

        /** Newly declared keys are appended to their containing block, before its next sibling. */
        int appendAt(List<String> path) {
            if (path.size() == 1) {
                return tree == null || tree instanceof MappingNode map && map.getValue().isEmpty() ? lines.size() : lastLine(tree, lines) + 1;
            }
            NodeTuple parent = find(tree, path.subList(0, path.size() - 1), positions);
            return parent == null ? -1 : lastLine(parent, lines) + 1;
        }

        List<String> unownedComments(Map<Integer, String> comments) {
            return comments.entrySet().stream().filter(e -> !owned[e.getKey()]).map(Map.Entry::getValue).toList();
        }

        Side(ConfigDocument document, Node tree, List<String> lines) {
            this.document = document;
            this.tree = tree;
            this.lines = lines;
            this.owned = new boolean[lines.size()];
            this.nodes = nodesByLine(tree, lines);
        }

        /**
         * Marks the span of the key at {@code path} - key line to the last line of its value, plus the
         * {@code commentLines} owned comment lines directly above it - and returns a reason when a line of that
         * span also holds a node of a path the write does not own, or the comment is not where it belongs.
         */
        String markValue(List<String> path, int commentLines) {
            NodeTuple tuple = find(tree, path, positions);
            if (tuple == null) {
                return "a key this write owns cannot be located in the file";
            }
            int keyLine = tuple.getKeyNode().getStartMark().getLine();
            int last = lastLine(tuple, lines);
            int first = keyLine - commentLines;
            if (!commentOrBlank(lines, first, keyLine)) {
                return COMMENT_NOT_LOCATED;
            }
            for (int line = first; line <= last; line++) {
                List<List<Object>> here = nodes.get(line);
                for (List<Object> other : here == null ? Collections.<List<Object>>emptyList() : here) {
                    if (!startsWith(other, path)) {
                        return "a key this write owns shares line " + (line + 1) + " with a key it does not own";
                    }
                }
            }
            values.put(path, new Span(keyLine, last + 1));
            spans.put(new SpanKey(path, 0), new Span(first, last + 1));
            mark(first, last + 1);
            return null;
        }

        /** Marks the {@code commentLines} owned comment lines directly above the key at {@code path}. */
        String markComment(List<String> path, int commentLines) {
            NodeTuple tuple = find(tree, path, positions);
            if (tuple == null) {
                return "a key this write owns cannot be located in the file";
            }
            int keyLine = tuple.getKeyNode().getStartMark().getLine();
            int first = keyLine - commentLines;
            if (!commentOrBlank(lines, first, keyLine)) {
                return COMMENT_NOT_LOCATED;
            }
            spans.put(new SpanKey(path, 1), new Span(first, keyLine));
            mark(first, keyLine);
            return null;
        }

        boolean markCommentRanges(ConfigDocument located, List<String> path, Map<Integer, Integer> ranges) {
            int part = 1;
            for (var range : new java.util.TreeMap<>(ranges).entrySet()) {
                List<Integer> source = located.commentSourceLines(path, range.getKey(), range.getValue());
                if (source == null || source.isEmpty()) { return false; }
                spans.put(new SpanKey(path, part++), new Span(source.getFirst(), source.getLast() + 1));
                for (int line : source) {
                    if (nodes.containsKey(line) || !commentOrBlank(lines, line, line + 1)) { return false; }
                    mark(line, line + 1);
                }
            }
            return true;
        }

        /**
         * Marks the key line of an expanded section ({@link EmptySections}): only that one line, and only when every node
         * on it is the section's own key or value - so a flow collection or a second key on the line is never owned.
         */
        String markSectionLine(List<String> section, int line) {
            List<List<Object>> here = nodes.get(line);
            for (List<Object> other : here == null ? Collections.<List<Object>>emptyList() : here) {
                if (!new ArrayList<Object>(section).equals(other)) {
                    return "a key this write owns shares line " + (line + 1) + " with a key it does not own";
                }
            }
            mark(line, line + 1);
            return null;
        }

        private void mark(int from, int to) {
            for (int line = Math.max(0, from); line < Math.min(to, owned.length); line++) {
                owned[line] = true;
            }
        }
    }

    /**
     * Whether an unowned line is unchanged: equal text including its terminator. One separator is not
     * operator content: the last line of a file without a final line break gains a line break when owned
     * lines are inserted after it (and loses it when the owned lines after it are removed); the line's own
     * text stays byte for byte, and check 4 keeps the file's final line break as it was.
     */
    private static boolean sameLine(List<String> before, int b, boolean[] beforeOwned, List<String> after, int a,
            boolean[] afterOwned) {
        String left = before.get(b);
        String right = after.get(a);
        if (left.equals(right)) {
            return true;
        }
        boolean appended = b == before.size() - 1 && !endsWithLineBreak(left) && a + 1 < after.size()
                && afterOwned[a + 1] && right.startsWith(left) && isLineBreak(right.substring(left.length()));
        boolean truncated = a == after.size() - 1 && !endsWithLineBreak(right) && b + 1 < before.size()
                && beforeOwned[b + 1] && left.startsWith(right) && isLineBreak(left.substring(right.length()));
        return appended || truncated;
    }

    private static boolean isLineBreak(String text) {
        return "\n".equals(text) || "\r\n".equals(text) || "\r".equals(text);
    }

    /**
     * Check 1: the rendered text holds exactly the edited values, and the edit stayed inside its paths. An expanded
     * section ({@link EmptySections}) held {@code null} and must now hold nothing but the inserted keys: once they are
     * stripped it is an empty mapping, which is read back as the {@code null} it was.
     */
    @SuppressWarnings("PMD.NPathComplexity") // Parse-back, value equality and the owned-path strip are independent checks.
    String verifyValues(ConfigDocument original, ConfigDocument candidate, String rendered,
            List<List<String>> changedValues, List<List<String>> expanded, boolean wholeFile) {
        fault.accept(OperatorFileWriter.Step.SELF_CHECK);
        ConfigDocument reparsed = parseOrNull(rendered);
        if (reparsed == null) {
            return "the rendered text would not parse back";
        }
        Map<String, Object> after = candidate.toPlain();
        String mismatch = PlainData.plainEquals(reparsed.toPlain(), after) ? null
                : "the rendered text would not hold the intended values";
        if (wholeFile) {
            return mismatch;
        }
        Map<String, Object> before = original.toPlain();
        for (List<String> path : changedValues) {
            strip(before, after, path);
        }
        for (List<String> section : expanded) {
            Object now = lookup(after, section);
            Object parent = lookup(after, section.subList(0, section.size() - 1));
            if (containsPath(before, section) && lookup(before, section) == null && now instanceof Map
                    && ((Map<?, ?>) now).isEmpty() && parent instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> holder = (Map<String, Object>) parent;
                holder.put(section.get(section.size() - 1), null);
            }
        }
        return PlainData.plainEquals(before, after) ? mismatch : "the write would change keys it does not own";
    }

    private static void strip(Map<String, Object> before, Map<String, Object> after, List<String> path) {
        remove(before, path);
        remove(after, path);
        // A mapping the edit created only to hold the owned key is part of that key.
        for (int k = path.size() - 1; k >= 1; k--) {
            List<String> prefix = path.subList(0, k);
            pruneCreatedMapping(before, after, prefix);
            pruneCreatedMapping(after, before, prefix);
        }
    }

    private static void pruneCreatedMapping(Map<String, Object> tree, Map<String, Object> other, List<String> prefix) {
        Object value = lookup(tree, prefix);
        if (value instanceof Map && ((Map<?, ?>) value).isEmpty() && lookup(other, prefix) == null
                && !containsPath(other, prefix)) {
            remove(tree, prefix);
        }
    }

    private static Object lookup(Map<String, Object> tree, List<String> path) {
        Object current = tree;
        for (String key : path) {
            if (!(current instanceof Map)) {
                return null;
            }
            current = ((Map<?, ?>) current).get(key);
        }
        return current;
    }

    private static boolean containsPath(Map<String, Object> tree, List<String> path) {
        Object current = tree;
        for (String key : path) {
            if (!(current instanceof Map) || !((Map<?, ?>) current).containsKey(key)) {
                return false;
            }
            current = ((Map<?, ?>) current).get(key);
        }
        return true;
    }

    private static void remove(Map<String, Object> tree, List<String> path) {
        Object parent = lookup(tree, path.subList(0, path.size() - 1));
        if (parent instanceof Map) {
            ((Map<?, ?>) parent).remove(path.get(path.size() - 1));
        }
    }

    private static List<String> topmostAbsentPrefix(ConfigDocument original, List<String> path) {
        for (int k = 1; k <= path.size(); k++) {
            if (!original.contains(path.subList(0, k))) {
                return path.subList(0, k);
            }
        }
        return path;
    }

    /**
     * How many lines directly above the key at {@code path} are its own comment in {@code document}: the
     * comment lines {@link ConfigDocument#blockComment(List)} reports, without the blank lines above them
     * (those are kept by every comment write). The file header and a deeper-indented trailing comment of the
     * previous section are not part of a key's comment, so they are never owned through it.
     */
    private static int commentLineCount(ConfigDocument document, List<String> path) {
        List<String> comment = document.blockComment(path);
        int leadingBlank = 0;
        while (leadingBlank < comment.size() && comment.get(leadingBlank) == null) {
            leadingBlank++;
        }
        return comment.size() - leadingBlank;
    }

    /** Whether every line in {@code [from, to)} is a comment line or blank; {@code false} when out of range. */
    private static boolean commentOrBlank(List<String> lines, int from, int to) {
        if (from < 0 || to > lines.size()) {
            return false;
        }
        for (int i = from; i < to; i++) {
            String text = lines.get(i).trim();
            if (text.startsWith("\uFEFF")) {
                text = text.substring(1).trim();
            }
            if (!text.isEmpty() && text.charAt(0) != '#') {
                return false;
            }
        }
        return true;
    }

    /**
     * The last line of {@code node} in {@code lines}. A block scalar ({@code |}, {@code >}) ends at its last content
     * line: SnakeYAML's end mark lies after the line breaks it consumed, which include the blank or whitespace-only
     * lines that follow a clipped or stripped value; those lines are the operator's separators, not the value, and are
     * never owned. With keep chomping ({@code |+}, {@code >+}) the blank lines the value keeps stay part of it (owned-span
     * rule revision 1, review round 1 IN-02).
     */
    private static int lastLine(Node node, List<String> lines) {
        if (node instanceof ScalarNode || isFlow(node)) {
            int start = node.getStartMark().getLine();
            int line = node.getEndMark().getLine();
            line = node.getEndMark().getColumn() == 0 && line > start ? line - 1 : line;
            return node instanceof ScalarNode ? withoutSeparatorLines((ScalarNode) node, start, line, lines) : line;
        }
        int last = node.getStartMark().getLine();
        if (node instanceof MappingNode) {
            for (NodeTuple tuple : ((MappingNode) node).getValue()) {
                last = Math.max(last, lastLine(tuple, lines));
            }
        } else if (node instanceof SequenceNode) {
            for (Node element : ((SequenceNode) node).getValue()) {
                last = Math.max(last, lastLine(element, lines));
            }
        }
        return last;
    }

    /**
     * A key with no value token ends on its key's line (#628). Its zero-text value's mark may sit on the next
     * key after a comment; that mark is not operator content and must not extend this key or its parent mapping.
     * The key itself still occupies its full span; explicit null tokens and collection entries are unchanged.
     */
    private static int lastLine(NodeTuple tuple, List<String> lines) {
        int keyLast = lastLine(tuple.getKeyNode(), lines);
        return ConfigDocument.writtenWithNoValue(tuple.getValueNode()) ? keyLast
                : Math.max(keyLast, lastLine(tuple.getValueNode(), lines));
    }

    private static int withoutSeparatorLines(ScalarNode scalar, int start, int end, List<String> lines) {
        if (scalar.getScalarStyle() != DumperOptions.ScalarStyle.LITERAL
                && scalar.getScalarStyle() != DumperOptions.ScalarStyle.FOLDED) {
            return end;
        }
        // The value keeps one trailing line break per kept blank line, plus the content's own (keep chomping).
        String value = scalar.getValue();
        int kept = 0;
        for (int i = value.length() - 1; i >= 0 && value.charAt(i) == '\n'; i--) {
            kept++;
        }
        int keptBlankLines = Math.max(0, kept - 1);
        int last = Math.min(end, lines.size() - 1);
        int blank = 0;
        while (last - blank > start && lines.get(last - blank).trim().isEmpty()) {
            blank++;
        }
        return last - Math.max(0, blank - keptBlankLines);
    }

    private static boolean isFlow(Node node) {
        return node instanceof MappingNode && ((MappingNode) node).getFlowStyle() == DumperOptions.FlowStyle.FLOW
                || node instanceof SequenceNode && ((SequenceNode) node).getFlowStyle() == DumperOptions.FlowStyle.FLOW;
    }

    /** The tuple of the key at {@code path} (the last duplicate wins, as on read), or {@code null}. */
    private static NodeTuple find(Node tree, List<String> path, ConfigDocumentNodes.KeyPositions positions) {
        Node current = tree;
        NodeTuple found = null;
        for (String key : path) {
            if (!(current instanceof MappingNode)) {
                return null;
            }
            MappingNode mapping = (MappingNode) current;
            int index = positions.indexOf(mapping, key);
            if (index < 0) { return null; }
            found = mapping.getValue().get(index);
            current = found.getValueNode();
        }
        return found;
    }

    /** For every line, the paths of the nodes on it: keys, scalars and flow collections (a list index is an Integer). */
    private static Map<Integer, List<List<Object>>> nodesByLine(Node tree, List<String> lines) {
        Map<Integer, List<List<Object>>> result = new LinkedHashMap<>();
        collect(tree, new ArrayList<Object>(), result, lines);
        return result;
    }

    private static void collect(Node node, List<Object> path, Map<Integer, List<List<Object>>> result, List<String> lines) {
        if (node instanceof ScalarNode || isFlow(node)) {
            record(node, path, result, lines);
        }
        if (node instanceof MappingNode) {
            for (NodeTuple tuple : ((MappingNode) node).getValue()) {
                List<Object> child = new ArrayList<>(path);
                child.add(identity(tuple.getKeyNode()));
                record(tuple.getKeyNode(), child, result, lines);
                // #628: a missing value has no text on its mark's line; the key was recorded above.
                if (!ConfigDocument.writtenWithNoValue(tuple.getValueNode())) {
                    collect(tuple.getValueNode(), child, result, lines);
                }
            }
        } else if (node instanceof SequenceNode) {
            List<Node> elements = ((SequenceNode) node).getValue();
            for (int i = 0; i < elements.size(); i++) {
                List<Object> child = new ArrayList<>(path);
                child.add(i);
                collect(elements.get(i), child, result, lines);
            }
        }
    }

    private static void record(Node node, List<Object> path, Map<Integer, List<List<Object>>> result, List<String> lines) {
        int last = lastLine(node, lines);
        for (int line = node.getStartMark().getLine(); line <= last; line++) {
            List<List<Object>> here = result.get(line);
            if (here == null) {
                here = new ArrayList<>();
                result.put(line, here);
            }
            here.add(path);
        }
    }

    private static boolean startsWith(List<Object> path, List<String> prefix) {
        if (path.size() < prefix.size()) {
            return false;
        }
        for (int i = 0; i < prefix.size(); i++) {
            if (!prefix.get(i).equals(path.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static List<Integer> unowned(boolean[] owned) {
        List<Integer> result = new ArrayList<>();
        for (int i = 0; i < owned.length; i++) {
            if (!owned[i]) {
                result.add(i);
            }
        }
        return result;
    }

    /** Anchors, aliases (a node reached twice) and merge keys; an empty document ({@code null} tree) has none. */
    static boolean usesAnchors(Node tree) {
        return tree != null && usesAnchors(tree, Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>()));
    }

    private static boolean usesAnchors(Node node, Set<Node> seen) {
        if (!seen.add(node) || node.getAnchor() != null) {
            return true;
        }
        if (node instanceof MappingNode) {
            for (NodeTuple tuple : ((MappingNode) node).getValue()) {
                if (Tag.MERGE.equals(tuple.getKeyNode().getTag()) || usesAnchors(tuple.getKeyNode(), seen)
                        || usesAnchors(tuple.getValueNode(), seen)) {
                    return true;
                }
            }
        } else if (node instanceof SequenceNode) {
            for (Node element : ((SequenceNode) node).getValue()) {
                if (usesAnchors(element, seen)) {
                    return true;
                }
            }
        }
        return false;
    }

    // --------------------------------------------------------------------------------------------- helpers

    /**
     * Splits {@code text} after every line break SnakeYAML counts ({@code \r\n}, {@code \r}, {@code \n},
     * U+0085, U+2028, U+2029), keeping the break with its line, so a node mark's line indexes this list.
     */
    static List<String> lines(String text) {
        List<String> result = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                i++;
            }
            if (c == '\r' || c == '\n' || c == '\u0085' || c == '\u2028' || c == '\u2029') {
                result.add(text.substring(start, i + 1));
                start = i + 1;
            }
        }
        if (start < text.length()) {
            result.add(text.substring(start));
        }
        return result;
    }

    private static boolean hasByteOrderMark(String text) {
        return text.startsWith("\uFEFF");
    }

    private static boolean endsWithLineBreak(String text) {
        if (text.isEmpty()) {
            return false;
        }
        char c = text.charAt(text.length() - 1);
        return c == '\n' || c == '\r' || c == '\u0085' || c == '\u2028' || c == '\u2029';
    }

    static Node compose(String text) {
        try (Reader reader = new UnicodeReader(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)))) {
            DumperOptions options = new DumperOptions();
            return new Yaml(new ConfigDocument.NodeConstructor(), new Representer(options), options,
                    ConfigDocument.loaderOptions()).compose(reader);
        } catch (YAMLException | IOException e) {
            return null;
        }
    }

    private static String identity(Node key) {
        try {
            return String.valueOf(new ConfigDocument.NodeConstructor().construct(key));
        } catch (YAMLException e) {
            return "\u0000unconstructable";
        }
    }

    static ConfigDocument parseOrNull(String text) {
        try {
            return ConfigDocument.parse(text);
        } catch (ConfigParseException | RuntimeException | StackOverflowError e) {
            return null;
        }
    }

}
