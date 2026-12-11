package com.ultikits.ultitools.config.document;

import static com.ultikits.ultitools.config.document.ConfigDocument.YAML_LINE_BREAK;
import static com.ultikits.ultitools.config.document.ConfigDocument.compose;
import static com.ultikits.ultitools.config.document.ConfigDocument.loaderOptions;
import static com.ultikits.ultitools.config.document.ConfigDocument.parse;
import static com.ultikits.ultitools.config.document.ConfigDocumentNodes.carryComments;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.comments.CommentType;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.emitter.Emitter;
import org.yaml.snakeyaml.events.CommentEvent;
import org.yaml.snakeyaml.events.Event;
import org.yaml.snakeyaml.events.ScalarEvent;
import org.yaml.snakeyaml.nodes.AnchorNode;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;
import org.yaml.snakeyaml.nodes.Tag;
import org.yaml.snakeyaml.resolver.Resolver;
import org.yaml.snakeyaml.serializer.Serializer;

final class ConfigDocumentRenderer {

    private static final Pattern WHITESPACE_ONLY_LINE = Pattern.compile("(?m)^ +$");

    private final String source;
    private final DocumentStyle style;
    private final boolean anchored;

    ConfigDocumentRenderer(String source, DocumentStyle style, boolean anchored) {
        this.source = source;
        this.style = style;
        this.anchored = anchored;
    }

    @SuppressWarnings("PMD.NPathComplexity") // Presentation options are independent and retain the existing emitter configuration order.
    String renderFrom(MappingNode out) {
        normalizeMultilineStrings(out, new IdentityHashMap<Node, Node>(), false);
        String text = emit(out, style);
        if (!style.finalLineBreak() && changedByMissingFinalLineBreak(text)) {
            normalizeMultilineStrings(out, new IdentityHashMap<Node, Node>(), true);
            text = emit(out, style);
        }
        if (style.upperCaseHex() || style.latin1AsUnicodeEscape()) {
            text = normalizeEscapes(text, style.upperCaseHex(), style.latin1AsUnicodeEscape());
        }
        if (!style.finalLineBreak() && text.endsWith("\n")) {
            text = text.substring(0, text.length() - 1);
        }
        if (!"\n".equals(style.lineBreak())) {
            text = text.replace("\n", style.lineBreak());
        }
        return style.byteOrderMark() ? "\uFEFF" + text : text;
    }

    /** The emitter's text, with unchanged block scalars' consumed separator lines restored from the source. */
    private String emit(Node out, DocumentStyle style) {
        StringWriter writer = new StringWriter();
        List<Event> events = serialize(out, writer, style);
        String text = WHITESPACE_ONLY_LINE.matcher(realignCommentsAfterBlankLines(writer.toString(), events)).replaceAll("");
        return preserveBlockScalarSeparators(text, out);
    }

    /**
     * #883: strip/clip chomping discards trailing empty lines from a scalar's value, not from the operator's file.
     * SnakeYAML consumes them while scanning, so they have no comment event for the emitter to reproduce. Reuse its
     * observed scalar boundaries rather than guessing where indentation (including an explicit indicator) ends.
     * Only unchanged block scalars still carry source marks; set/merge replacements have no marks. Their complete
     * source spelling, including chomping, significant spaces and consumed empty lines, is copied into the matching
     * emitted scalar. A scalar without trailing empty lines is left to the existing renderer.
     * <p>
     * This grants no write ownership: the gate still parses the result back, verifies every value and compares all
     * unowned bytes. Unlocatable spans, changed indentation or an unparseable emission keep the original rendering,
     * which the gate refuses if it cannot preserve the operator's content. Line breaks are restored to the document's
     * style by renderFrom after this UNIX-line-break emission, just as for every other rendered line.
     */
    @SuppressWarnings("PMD.NPathComplexity") // Independent alignment guards keep each ambiguous restoration fail-closed.
    private String preserveBlockScalarSeparators(String text, Node out) {
        List<ScalarNode> written = scalars(out);
        boolean hasSourceBlock = false;
        for (ScalarNode scalar : written) {
            hasSourceBlock |= isBlockScalar(scalar) && scalar.getStartMark() != null;
        }
        if (anchored || !hasSourceBlock) {
            return text;
        }
        List<ScalarNode> read;
        try {
            read = scalars(compose(text));
        } catch (ConfigParseException e) {
            return text;
        }
        if (written.size() != read.size()) {
            return text;
        }
        String body = source.startsWith("\uFEFF") ? source.substring(1) : source;
        StringBuilder result = new StringBuilder(text.length());
        int copied = 0;
        for (int i = 0; i < written.size(); i++) {
            ScalarNode original = written.get(i);
            ScalarNode emitted = read.get(i);
            int[] before = isBlockScalar(original) ? scalarLineRegion(body, original) : null;
            if (before == null) {
                continue;
            }
            int[] after = scalarLineRegion(text, emitted);
            if (after == null || original.getStartMark().getColumn() != emitted.getStartMark().getColumn()) {
                continue;
            }
            String spelling = body.substring(before[0], before[1]);
            List<String> lines = OperatorFileWriter.lines(spelling);
            if (lines.size() < 2 || !lines.get(lines.size() - 1).trim().isEmpty()) {
                continue;
            }
            if (after[0] < copied) {
                return text;
            }
            result.append(text, copied, after[0]);
            result.append(YAML_LINE_BREAK.matcher(spelling).replaceAll("\n"));
            copied = after[1];
        }
        return result.append(text, copied, text.length()).toString();
    }

    /** Scalar nodes in serialization order; unlike Serializer's events these retain the source marks. */
    private static List<ScalarNode> scalars(Node tree) {
        List<ScalarNode> result = new ArrayList<>();
        collectScalars(tree, result, Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>()));
        return result;
    }

    private static void collectScalars(Node node, List<ScalarNode> result, Set<Node> seen) {
        if (node == null || !seen.add(node)) {
            return;
        }
        if (node instanceof ScalarNode) {
            result.add((ScalarNode) node);
        } else if (node instanceof MappingNode) {
            for (NodeTuple tuple : ((MappingNode) node).getValue()) {
                collectScalars(tuple.getKeyNode(), result, seen);
                collectScalars(tuple.getValueNode(), result, seen);
            }
        } else if (node instanceof SequenceNode) {
            for (Node child : ((SequenceNode) node).getValue()) {
                collectScalars(child, result, seen);
            }
        }
    }

    /**
     * A block span excludes indentation consumed on the following line. A one-line scalar includes its terminating
     * line break (the emitter can quote an empty block scalar); only whitespace or a comment may follow its token.
     * Mark indices count Unicode code points, not UTF-16 characters. Tagged/anchored block headers are not restored.
     */
    @SuppressWarnings("PMD.NPathComplexity") // Validate marks, physical indentation and token tails separately before copying bytes.
    private static int[] scalarLineRegion(String text, ScalarNode scalar) {
        if (scalar.getStartMark() == null || scalar.getEndMark() == null) {
            return null;
        }
        boolean block = isBlockScalar(scalar);
        int start = scalar.getStartMark().getIndex();
        int end = scalar.getEndMark().getIndex();
        if (start < 0 || end <= start || end > text.codePointCount(0, text.length())) {
            return null;
        }
        int from = text.offsetByCodePoints(0, start);
        int to = text.offsetByCodePoints(0, end);
        if (block) {
            int columnStart = text.offsetByCodePoints(0, end - scalar.getEndMark().getColumn());
            // Consecutive CR breaks can leave a nonzero end column. Trim only actual consumed indentation,
            // never a line break or content merely because its mark reports a column.
            if (columnStart >= from && text.substring(columnStart, to).replace(" ", "").isEmpty()) {
                to = columnStart;
            }
            return text.charAt(from) == '|' || text.charAt(from) == '>' ? new int[] {from, to} : null;
        }
        if (scalar.getStartMark().getLine() != scalar.getEndMark().getLine()) {
            return null;
        }
        java.util.regex.Matcher lineBreak = YAML_LINE_BREAK.matcher(text);
        if (!lineBreak.find(to)) {
            return null;
        }
        String rest = text.substring(to, lineBreak.start()).trim();
        return rest.isEmpty() || rest.startsWith("#") ? new int[] {from, lineBreak.end()} : null;
    }

    private static boolean isBlockScalar(ScalarNode scalar) {
        return scalar.getScalarStyle() == DumperOptions.ScalarStyle.LITERAL
                || scalar.getScalarStyle() == DumperOptions.ScalarStyle.FOLDED;
    }

    /**
     * Whether dropping the emitted text's final line break (a file without one keeps that style) would change a value:
     * only a block scalar running to the end of the document can be changed, e.g. {@code |} ending a file whose last
     * value ends with a line break. Then every multi-line string is written double-quoted instead (the #592
     * measurement's adjacent finding: quoting every block scalar of such a file whenever it is written changed bytes no
     * write owned, so the write gate refused every write to it).
     */
    private static boolean changedByMissingFinalLineBreak(String text) {
        if (!text.endsWith("\n")) {
            return false;
        }
        try {
            return !PlainData.plainEquals(parse(text.substring(0, text.length() - 1)).toPlain(), parse(text).toPlain());
        } catch (ConfigParseException | RuntimeException e) {
            return true;
        }
    }

    /**
     * Serializes {@code out} exactly as {@code Yaml#serialize(Node, Writer)} does (the same {@link Serializer},
     * {@link Emitter}, options and resolver), recording every event the emitter receives, so the comment lines it
     * writes can be located afterwards by position (17-64 route change (i)).
     *
     * @return the events, in the order the emitter wrote them
     */
    private static List<Event> serialize(Node out, Writer writer, DocumentStyle style) {
        DumperOptions options = dumperOptions(style);
        Emitter emitter = new Emitter(writer, options);
        List<Event> events = new ArrayList<>();
        Serializer serializer = new Serializer(event -> {
            events.add(event);
            emitter.emit(event);
        }, new Resolver(), options, null);
        try {
            serializer.open();
            serializer.serialize(out);
            serializer.close();
        } catch (IOException e) {
            throw new YAMLException(e);
        }
        return events;
    }

    /**
     * Puts back every comment line SnakeYAML's emitter misplaces after a blank line (17-64 review round 1 R1-01,
     * route change (i)). The emitter ({@code Emitter#writeCommentLines}, SnakeYAML 2.2) writes the first comment
     * line after a blank line of a comment run at its current indentation plus the run's own column again - doubled
     * indentation in a nested block - and every other line of the run at the run's column.
     * <p>
     * Nothing is injected into the document's text: the lines are located by position. The comment events the
     * emitter received (in order, each carrying its original line's position) are matched one to one with the comment
     * events of the emitted text read back; when the two sequences differ in length, type or text (a blank line
     * matches a blank line by type: in memory its text is empty, read back it is the line break), the emitted text is
     * returned unchanged. Each misplaced line - a comment line right after a blank line, with an earlier comment
     * line in the same run - is written at its own original column, or, for a line added in memory (it has no
     * position), at the column of the run's first comment line as emitted. Lines are located with the reader's own
     * line numbering ({@link #moveComments}), and every move is checked before any is applied, so a misalignment
     * leaves the output as emitted (review round 3).
     */
    @SuppressWarnings("PMD.NPathComplexity") // Each move is located and checked against the reader's line breaks before any is applied.
    private static String realignCommentsAfterBlankLines(String text, List<Event> events) {
        List<CommentEvent> written = new ArrayList<>();
        for (Event event : events) {
            if (event instanceof CommentEvent) {
                written.add((CommentEvent) event);
            }
        }
        if (written.isEmpty()) {
            return text;
        }
        List<CommentEvent> read = new ArrayList<>();
        try (Reader reader = new StringReader(text)) {
            for (Event event : new Yaml(loaderOptions()).parse(reader)) {
                if (event instanceof CommentEvent) {
                    read.add((CommentEvent) event);
                }
            }
        } catch (IOException | YAMLException e) {
            return text;
        }
        if (read.size() != written.size()) {
            return text;
        }
        for (int i = 0; i < read.size(); i++) {
            CommentType type = read.get(i).getCommentType();
            if (type != written.get(i).getCommentType()
                    || type != CommentType.BLANK_LINE && !read.get(i).getValue().equals(written.get(i).getValue())) {
                return text;
            }
        }
        List<CommentMove> moves = new ArrayList<>();
        int index = 0;
        int firstColumn = -1;
        boolean afterBlank = false;
        for (Event event : events) {
            if (!(event instanceof CommentEvent) || ((CommentEvent) event).getCommentType() == CommentType.IN_LINE) {
                index += event instanceof CommentEvent ? 1 : 0;
                firstColumn = -1;
                afterBlank = false;
                continue;
            }
            CommentEvent comment = (CommentEvent) event;
            CommentEvent back = read.get(index++);
            org.yaml.snakeyaml.error.Mark at = back.getStartMark();
            if (comment.getCommentType() == CommentType.BLANK_LINE) {
                afterBlank = firstColumn >= 0;
                continue;
            }
            if (firstColumn < 0) {
                firstColumn = at.getColumn();
            } else if (afterBlank) {
                int column = comment.getStartMark() != null ? comment.getStartMark().getColumn() : firstColumn;
                if (column != at.getColumn()) {
                    moves.add(new CommentMove(at.getLine(), at.getColumn(), column, "#" + back.getValue()));
                }
            }
            afterBlank = false;
        }
        return moves.isEmpty() ? text : moveComments(text, moves);
    }

    /** One comment line to re-indent: where the reader found it, and what must be there for the move to apply. */
    static final class CommentMove {
        private final int line;
        private final int column;
        private final int target;
        private final String expected;

        /**
         * @param line     the line, numbered as SnakeYAML's reader numbers it (0-based)
         * @param column   the column of its {@code #} in the emitted text
         * @param target   the column to write it at
         * @param expected the line's exact text from its {@code #} to the line break: {@code "#"} + the comment
         */
        CommentMove(int line, int column, int target, String expected) {
            this.line = line;
            this.column = column;
            this.target = target;
            this.expected = expected;
        }
    }

    /**
     * Re-indents comment lines of {@code text}; every other character is copied unchanged. Lines are counted exactly as
     * SnakeYAML's reader counts them - {@code \r\n}, {@code \r}, {@code \n}, U+0085, U+2028, U+2029 each end a line
     * (review round 3 R3-01: the emitter writes U+2028 and U+2029 raw inside a value). Before any line is changed every
     * move is checked: its line must hold, at the expected column, exactly {@code #} plus its comment, with only spaces
     * before it; when one move fails the check, {@code text} is returned as it is, so a misalignment can never move a
     * line it did not mean (review round 3 self-check).
     *
     * @param text  the emitted text
     * @param moves the lines to re-indent
     * @return the realigned text, or {@code text} unchanged
     */
    static String moveComments(String text, List<CommentMove> moves) {
        List<int[]> lines = readerLines(text);
        Map<Integer, CommentMove> byLine = new java.util.TreeMap<>();
        for (CommentMove move : moves) {
            if (move.line < 0 || move.line >= lines.size() || byLine.put(move.line, move) != null) {
                return text;
            }
            String content = text.substring(lines.get(move.line)[0], lines.get(move.line)[1]);
            if (move.column >= content.length() || !content.substring(move.column).equals(move.expected)
                    || !content.substring(0, move.column).replace(" ", "").isEmpty()) {
                return text;
            }
        }
        StringBuilder result = new StringBuilder(text.length());
        int copied = 0;
        for (CommentMove move : byLine.values()) {
            int start = lines.get(move.line)[0];
            result.append(text, copied, start);
            for (int i = 0; i < move.target; i++) {
                result.append(' ');
            }
            copied = start + move.column;
        }
        result.append(text, copied, text.length());
        return result.toString();
    }

    /** Each line's {start, end of content} in {@code text}, with SnakeYAML's reader's line breaks. */
    private static List<int[]> readerLines(String text) {
        List<int[]> lines = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean crlf = c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n';
            if (crlf || c == '\r' || c == '\n' || c == '\u0085' || c == '\u2028' || c == '\u2029') {
                lines.add(new int[] {start, i});
                i += crlf ? 1 : 0;
                start = i + 1;
            }
        }
        lines.add(new int[] {start, text.length()});
        return lines;
    }

    /** Escapes preserve NEL (which the scanner normalizes) and no-EOF multiline string content. */
    private static Node normalizeMultilineStrings(Node node, Map<Node, Node> normalized, boolean preserveNoEof) {
        Node previous = normalized.get(node);
        if (previous != null) {
            return previous;
        }
        normalized.put(node, node);
        if (node instanceof ScalarNode && Tag.STR.equals(node.getTag())) {
            ScalarNode scalar = (ScalarNode) node;
            if ((scalar.getValue().indexOf('\u0085') >= 0 || preserveNoEof
                    && (scalar.getValue().indexOf('\r') >= 0 || scalar.getValue().indexOf('\n') >= 0))
                    && scalar.getScalarStyle() != DumperOptions.ScalarStyle.DOUBLE_QUOTED) {
                ScalarNode replacement = new ScalarNode(scalar.getTag(), scalar.getValue(), scalar.getStartMark(),
                        scalar.getEndMark(), DumperOptions.ScalarStyle.DOUBLE_QUOTED);
                carryPresentation(node, replacement);
                normalized.put(node, replacement);
                return replacement;
            }
        } else if (node instanceof MappingNode) {
            List<NodeTuple> tuples = ((MappingNode) node).getValue();
            for (int i = 0; i < tuples.size(); i++) {
                NodeTuple tuple = tuples.get(i);
                Node key = normalizeMultilineStrings(tuple.getKeyNode(), normalized, preserveNoEof);
                Node value = normalizeMultilineStrings(tuple.getValueNode(), normalized, preserveNoEof);
                if (key != tuple.getKeyNode() || value != tuple.getValueNode()) {
                    tuples.set(i, new NodeTuple(key, value));
                }
            }
        } else if (node instanceof SequenceNode) {
            List<Node> elements = ((SequenceNode) node).getValue();
            for (int i = 0; i < elements.size(); i++) {
                elements.set(i, normalizeMultilineStrings(elements.get(i), normalized, preserveNoEof));
            }
        } else if (node instanceof AnchorNode) {
            Node real = ((AnchorNode) node).getRealNode();
            Node replacement = normalizeMultilineStrings(real, normalized, preserveNoEof);
            if (replacement != real) {
                AnchorNode anchor = new AnchorNode(replacement);
                carryPresentation(node, anchor);
                normalized.put(node, anchor);
                return anchor;
            }
        }
        return node;
    }

    private static void carryPresentation(Node from, Node to) {
        to.setAnchor(from.getAnchor());
        to.setType(from.getType());
        to.setTwoStepsConstruction(from.isTwoStepsConstruction());
        carryComments(from, to);
    }

    /**
     * Rewrites the escapes inside every double-quoted scalar into the file's own form: {@code \}{@code xHH}
     * as {@code \}{@code u00HH} when {@code latin1AsU}, and hex digits in upper case when {@code upper}.
     */
    @SuppressWarnings("PMD.NPathComplexity") // Independent escape-style options are applied in the existing scan order.
    private static String normalizeEscapes(String text, boolean upper, boolean latin1AsU) {
        StringBuilder result = new StringBuilder(text.length() + 16);
        int copied = 0;
        for (Event event : new Yaml(loaderOptions()).parse(new StringReader(text))) {
            if (!(event instanceof ScalarEvent)
                    || ((ScalarEvent) event).getScalarStyle() != DumperOptions.ScalarStyle.DOUBLE_QUOTED) {
                continue;
            }
            int start = text.offsetByCodePoints(0, event.getStartMark().getIndex());
            int end = text.offsetByCodePoints(0, event.getEndMark().getIndex());
            result.append(text, copied, start);
            for (int i = start; i < end; i++) {
                char c = text.charAt(i);
                if (c != '\\' || i + 1 >= end) {
                    result.append(c);
                    continue;
                }
                char kind = text.charAt(i + 1);
                int digits = kind == 'x' ? 2 : kind == 'u' ? 4 : kind == 'U' ? 8 : 0;
                String hex = text.substring(i + 2, Math.min(i + 2 + digits, end));
                if (upper) {
                    hex = hex.toUpperCase(Locale.ROOT);
                }
                if (kind == 'x' && latin1AsU) {
                    result.append("\\u00").append(hex);
                } else {
                    result.append(c).append(kind).append(hex);
                }
                i += 1 + hex.length();
            }
            copied = end;
        }
        return result.append(text, copied, text.length()).toString();
    }

    private static DumperOptions dumperOptions(DocumentStyle style) {
        DumperOptions options = style.dumperOptions();
        // Keep the anchor names the file uses; only nodes shared by an alias are anchored on output.
        options.setAnchorGenerator(node -> node.getAnchor() != null ? node.getAnchor() : "id" + System.identityHashCode(node));
        return options;
    }
}
