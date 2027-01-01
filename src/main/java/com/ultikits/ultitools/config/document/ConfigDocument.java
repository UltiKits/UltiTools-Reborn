package com.ultikits.ultitools.config.document;

import static com.ultikits.ultitools.config.document.ConfigDocumentNodes.carryComments;
import static com.ultikits.ultitools.config.document.ConfigDocumentNodes.isBlockCollection;
import static com.ultikits.ultitools.config.document.ConfigDocumentNodes.moveInLineCommentsToKey;
import static com.ultikits.ultitools.config.document.ConfigDocumentNodes.newNode;
import static com.ultikits.ultitools.config.document.ConfigDocumentNodes.removeTuples;
import static com.ultikits.ultitools.config.document.ConfigDocumentNodes.retainDescendantEnds;

import com.ultikits.ultitools.config.document.ConfigDocumentNodes.Expansion;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.jetbrains.annotations.ApiStatus;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.comments.CommentLine;
import org.yaml.snakeyaml.comments.CommentType;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.events.AliasEvent;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;
import org.yaml.snakeyaml.nodes.Tag;
import org.yaml.snakeyaml.reader.UnicodeReader;
import org.yaml.snakeyaml.representer.Representer;

/**
 * One config file as a document: SnakeYAML's own node tree (comments, quoting and layout as they are in
 * the file) plus the plain-data view of its values, addressed by key arrays.
 * <p>
 * <b>Reading.</b> The text is composed with SnakeYAML's node API using the options Bukkit's
 * {@code YamlConfiguration} uses (aliases and code points unlimited, nesting depth 100) with comment
 * processing on. Values are constructed with a {@link SafeConstructor}, so a global tag such as
 * {@code !!java.util.UUID} is refused, and a map key's identity is {@code String.valueOf} of its
 * constructed value, exactly the rule Bukkit's {@code YamlConfiguration#fromNodeTree} applies:
 * {@code yes:} is the key {@code "true"}, {@code 1:} the key {@code "1"}; a duplicate key's last value
 * wins; merge keys ({@code <<}) are flattened. Unlike Bukkit, a key is never split at {@code .}:
 * {@code "o.O"} and {@code wave.} are single keys. A key's original node is kept, so it is written back with
 * its original text. Values YAML itself types outside plain data (a timestamp reads as a
 * {@code java.util.Date}, {@code !!binary} as a {@code byte[]}, {@code !!set} as a {@code Set}) are
 * returned as they are; the binding layer reports them.
 * <p>
 * <b>Writing.</b> {@link #set(List, Object)} accepts plain data only (see {@link PlainData}) and changes
 * only what differs: an equal value keeps its node, a changed map is merged key by key, a
 * same-size list element by element, a changed string keeps its quote style, and every replaced node keeps
 * its comments. {@link #render()} serializes the whole node tree through SnakeYAML, preserving content,
 * comments and document style; the rendering itself may normalize operator spacing. Comments on individual
 * list items are kept only while the list keeps its length - the same as Bukkit, which keeps none.
 * A document holding an anchor, an alias
 * or a merge key is re-rendered from its plain data once changed (every value equal, anchors expanded, the
 * comments of keys that still exist carried over), as Bukkit renders every file.
 * <p>
 * No caller publishes a rendering as it is: every write to a configuration file goes through
 * {@link OperatorFileWriter}, which refuses a rendering that would change any byte outside the keys the write
 * owns (so normalized spacing or an expanded anchor is never written) and never writes an anchored file.
 * <p>
 * <b>Comments.</b> SnakeYAML attaches a comment to the node after it. Two placements are adjusted when the
 * file is read, without changing the rendered text: the file header (the comment lines before the first
 * key, up to the last blank line among them, Bukkit's own rule) belongs to the document rather than to the
 * first key; and a comment indented deeper than the key it precedes is the trailing comment of the
 * previous section, and is kept there. The framework writes a comment only through
 * {@link #setFrameworkComment(List, List)}.
 * <p>
 * Instances are not thread-safe; the entity that owns a document confines it.
 *
 * @since 6.3.0
 */
@ApiStatus.Internal
public final class ConfigDocument {

    /** Bukkit's {@code YamlConfiguration} nesting limit, kept for compatibility. */
    static final int NESTING_DEPTH_LIMIT = 100;

    static final Pattern YAML_LINE_BREAK = Pattern.compile("\r\n|[\r\n\u0085\u2028\u2029]");

    private final DocumentStyle style;
    private final boolean anchored;
    private final String source;
    private final Map<String, Object> plain;
    private final Map<List<String>, Map.Entry<String, String>> unquoted;
    private final NodeConstructor keyConstructor = new NodeConstructor();
    private MappingNode root;
    private boolean modified;
    private final Set<List<String>> editedComments = new HashSet<>();

    /** @return original spelling and YAML reading by path, for text diagnostics at load time */
    public Map<List<String>, Map.Entry<String, String>> unquoted() { return unquoted; }

    boolean commentsWithin(OwnedPaths owned, ConfigDocument original) {
        for (List<String> path : editedComments) {
            // Inserting a key also owns its new comment. An existing key needs explicit ownership.
            if (!original.contains(path)) { continue; }
            if (!owned.comments().contains(path)) { return false; }
            Integer run = owned.commentRun(path);
            if (run != null) {
                List<String> before = original.blockCommentAsWritten(path);
                List<String> after = blockCommentAsWritten(path);
                int kept = before.size() - run;
                if (kept < 0 || after.size() < kept || !before.subList(0, kept).equals(after.subList(0, kept))) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Sections left with no value that this document made sections again, with the comment lines indented under them. */
    private final List<Expansion> expansions = new ArrayList<>();

    private ConfigDocument(String source, MappingNode root, Map<String, Object> plain, DocumentStyle style,
            boolean anchored, Map<List<String>, Map.Entry<String, String>> unquoted) {
        this.unquoted = Collections.unmodifiableMap(unquoted);
        this.source = source;
        this.root = root;
        this.plain = plain;
        this.style = style;
        this.anchored = anchored;
    }

    /**
     * Returns an empty document, as for a file that does not exist yet, in the default style.
     *
     * @return a document without keys
     */
    public static ConfigDocument empty() {
        return new ConfigDocument("", null, new LinkedHashMap<String, Object>(), DocumentStyle.defaults(), false, Map.of());
    }

    /**
     * Parses a config file's text.
     *
     * @param text the file's content
     * @return the document
     * @throws ConfigParseException if the text is not valid YAML, holds a tag this layer does not construct,
     *                              is deeper than the nesting limit, or its top level is not a mapping
     */
    public static ConfigDocument parse(String text) throws ConfigParseException {
        Node written = compose(text);
        if (written != null && !(written instanceof MappingNode)) {
            throw new ConfigParseException("Top level is not a map (found a " + written.getNodeId() + ")", null);
        }
        MappingNode root = (MappingNode) written;
        if (root != null && (Tag.COMMENT.equals(root.getTag()) || !(root.getValue() instanceof ArrayList))) {
            // A file holding only comments composes to an immutable placeholder; keep its comments on a real,
            // empty top-level mapping so keys can be added below them.
            MappingNode mapping = new MappingNode(Tag.MAP, new ArrayList<>(root.getValue()), DumperOptions.FlowStyle.BLOCK);
            carryComments(root, mapping);
            root = mapping;
        }
        boolean anchored = root != null && hasAnchors(root, Collections.newSetFromMap(new IdentityHashMap<>()));
        PlainReader reader = new PlainReader(anchored ? text : "");
        Map<String, Object> plain = new LinkedHashMap<>();
        if (root != null) {
            // The plain view is built from a second, independent tree: reading flattens merge keys and drops
            // duplicate keys in place (as Bukkit does), which must not touch the tree that is written back.
            Node read = compose(text);
            try {
                plain = reader.readMapping((MappingNode) read);
            } catch (YAMLException e) {
                throw new ConfigParseException(e.getMessage(), e);
            }
        }
        DocumentStyle style = DocumentStyle.detect(text, root);
        if (root != null) {
            ConfigDocumentCommentPlacement.adjust(root);
        }
        return new ConfigDocument(text, root, plain, style, anchored, reader.unquoted);
    }

    /**
     * Reads a config file. Never throws: the result is {@link ConfigLoadResult.State#ABSENT ABSENT},
     * {@link ConfigLoadResult.State#LOADED LOADED} (with the document and the SHA-256 of the bytes read),
     * {@link ConfigLoadResult.State#UNREADABLE UNREADABLE} (with the I/O failure) or
     * {@link ConfigLoadResult.State#UNPARSEABLE UNPARSEABLE} (with the parser's message). Temporary files an
     * interrupted write left beside the file are deleted first (see {@link AtomicConfigWriter}).
     *
     * @param file the config file
     * @return what was found
     */
    public static ConfigLoadResult load(Path file) {
        return load(file, AtomicConfigWriter.FILES_FOR_LOAD);
    }

    static ConfigLoadResult load(Path file, AtomicConfigWriter.FileOperations files) {
        synchronized (AtomicConfigWriter.WRITE_LOAD_LOCK) {
            return loadLocked(file, files, true, false);
        }
    }

    /** Read-only opt-in gate load: no stale-temp scan, backup cleanup or final-link traversal. */
    static ConfigLoadResult loadForStrictWrite(Path file) {
        synchronized (AtomicConfigWriter.WRITE_LOAD_LOCK) {
            return loadLocked(file, AtomicConfigWriter.FILES_FOR_LOAD, false, true);
        }
    }

    /** Reads the startup overlay, or reads the legacy target without touching backup or temporary files. */
    @ApiStatus.Internal
    public static ConfigLoadResult loadForStartup(Path file, byte[] projected) {
        if (projected != null) { return parseBytes(file, projected); }
        synchronized (AtomicConfigWriter.WRITE_LOAD_LOCK) {
            return loadLocked(file, AtomicConfigWriter.FILES_FOR_LOAD, false, false);
        }
    }

    /** Strict UTF-8 decoding remains in loadLocked; this read itself never follows a final symlink. */
    static byte[] readForStrictWrite(Path file) throws IOException {
        try (InputStream input = java.nio.file.Files.newInputStream(file, java.nio.file.LinkOption.NOFOLLOW_LINKS);
                ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        }
    }

    private static ConfigLoadResult loadLocked(Path file, AtomicConfigWriter.FileOperations files, boolean maintenance,
            boolean strict) {
        if (maintenance) {
            AtomicConfigWriter.deleteStaleTemporaries(file);
        }
        byte[] bytes;
        Path destination;
        try {
            destination = strict ? file : AtomicConfigWriter.resolve(file);
            bytes = strict ? readForStrictWrite(destination) : files.read(destination);
        } catch (NoSuchFileException e) {
            return ConfigLoadResult.absent(file);
        } catch (IOException e) {
            return ConfigLoadResult.unreadable(file, e);
        } catch (SecurityException | UncheckedIOException e) {
            return ConfigLoadResult.unreadable(file, new IOException(e.getMessage(), e));
        }
        ConfigLoadResult loaded = parseBytes(file, bytes);
        if (maintenance && loaded.state() == ConfigLoadResult.State.LOADED) {
            AtomicConfigWriter.deleteBackupAfterLoad(destination, files);
        }
        return loaded;
    }

    private static ConfigLoadResult parseBytes(Path file, byte[] bytes) {
        try {
            return ConfigLoadResult.loaded(file, parse(StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString()), sha256(bytes));
        } catch (CharacterCodingException e) {
            return ConfigLoadResult.unparseable(file, "Config file is not valid UTF-8: " + e.getMessage());
        } catch (ConfigParseException e) {
            return ConfigLoadResult.unparseable(file, e.getMessage(), e.getCause());
        } catch (StackOverflowError e) {
            return ConfigLoadResult.unparseable(file, "Config nesting depth exceeds " + NESTING_DEPTH_LIMIT);
        } catch (RuntimeException e) {
            return ConfigLoadResult.unparseable(file, e.getClass().getName() + ": " + e.getMessage(), e);
        }
    }

    /**
     * Returns the plain value at {@code path}, or {@code null} when the path is absent (use
     * {@link #contains(List)} to tell an absent key from an explicit {@code null}).
     *
     * @param path the key path, one element per mapping level
     * @return a copy of the value
     */
    public Object get(List<String> path) {
        return PlainData.copy(valueAt(path));
    }

    /** Read-only view for verification. Never expose mutable document data to callers. */
    Object valueAt(List<String> path) {
        Object current = plain;
        for (String key : path) {
            if (!(current instanceof Map) || !((Map<?, ?>) current).containsKey(key)) {
                return null;
            }
            current = ((Map<?, ?>) current).get(key);
        }
        return current;
    }

    /**
     * Returns whether the file holds a value (possibly {@code null}) at {@code path}.
     *
     * @param path the key path
     * @return whether the path is present
     */
    public boolean contains(List<String> path) {
        Object current = plain;
        for (String key : path) {
            if (!(current instanceof Map) || !((Map<?, ?>) current).containsKey(key)) {
                return false;
            }
            current = ((Map<?, ?>) current).get(key);
        }
        return true;
    }

    /**
     * Returns every place this document holds a declared setting path: each way of splitting {@code dottedPath} at its
     * dots into keys the document holds, the last one present (an explicit {@code null} included). {@code a.b.c} is read
     * as {@code a -> b -> c}, {@code a.b -> c}, {@code a -> b.c} or the single key {@code a.b.c}, the way Bukkit's
     * {@code YamlConfiguration} - which splits every key at its dots - reads the same file, so a setting the operator
     * wrote as a flat dotted key is that setting (#612). Keys inside the setting's value are not split: this addresses
     * the setting itself, never an entry of a map it holds.
     *
     * @param dottedPath a declared setting path, such as {@code features.chat}
     * @return the readings found, nested forms first; empty when the document does not hold the setting, two or more
     *         when it holds it in several forms
     * @since 6.3.0
     */
    public List<List<String>> readings(String dottedPath) {
        return readings(plain, dottedPath);
    }

    /**
     * {@link #readings(String)} over a plain-data tree, such as a copy of a document taken at load.
     *
     * @param tree       the top-level mapping
     * @param dottedPath a declared setting path
     * @return the readings found, nested forms first
     * @since 6.3.0
     */
    public static List<List<String>> readings(Map<?, ?> tree, String dottedPath) {
        List<List<String>> found = new ArrayList<>();
        collectReadings(tree, dottedPath.split("\\.", -1), 0, new ArrayList<String>(), found);
        return found;
    }

    /**
     * Where a declared setting this document does not hold belongs (#614): the readings ({@link #readings(String)}) of the
     * longest proper prefix of {@code dottedPath} that this document holds as a section - a mapping, or a key with no
     * value. An insert goes below one of them, the rest of the path as nested keys, so a section the operator wrote in
     * flat dotted form ({@code a.b:}) gets the setting in place and never a second, nested copy ({@code a: b:}), which
     * Bukkit's {@code YamlConfiguration} would read as replacing the first. Each returned path joins with {@code .} to the
     * same prefix.
     *
     * @param dottedPath a declared setting path
     * @return the section readings of the longest held prefix, nested forms first; empty when no prefix is held as a
     *         section; two or more when the document holds that section in several forms
     * @since 6.3.0
     */
    public List<List<String>> heldSections(String dottedPath) {
        String[] parts = dottedPath.split("\\.", -1);
        StringBuilder prefix = new StringBuilder();
        List<String> prefixes = new ArrayList<>();
        for (int k = 0; k < parts.length - 1; k++) {
            if (k > 0) {
                prefix.append('.');
            }
            prefix.append(parts[k]);
            prefixes.add(prefix.toString());
        }
        for (int k = prefixes.size() - 1; k >= 0; k--) {
            List<List<String>> sections = new ArrayList<>();
            for (List<String> reading : readings(plain, prefixes.get(k))) {
                Object value = get(reading);
                if (value == null || value instanceof Map) {
                    sections.add(reading);
                }
            }
            if (!sections.isEmpty()) {
                return sections;
            }
        }
        return Collections.emptyList();
    }

    private static void collectReadings(Object node, String[] parts, int from, List<String> prefix, List<List<String>> found) {
        if (!(node instanceof Map)) {
            return;
        }
        Map<?, ?> map = (Map<?, ?>) node;
        StringBuilder key = new StringBuilder();
        for (int end = from; end < parts.length; end++) {
            if (end > from) {
                key.append('.');
            }
            key.append(parts[end]);
            String name = key.toString();
            if (!map.containsKey(name)) {
                continue;
            }
            List<String> path = new ArrayList<>(prefix);
            path.add(name);
            if (end == parts.length - 1) {
                found.add(path);
            } else {
                collectReadings(map.get(name), parts, end + 1, path, found);
            }
        }
    }

    /**
     * Returns a copy of the whole document as plain data, in file order.
     *
     * @return the top-level mapping
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> toPlain() {
        return (Map<String, Object>) PlainData.copy(plain);
    }

    /**
     * Stores a plain value at {@code path}, creating missing mappings on the way. A value equal to the
     * current one (see {@link PlainData#plainEquals}) changes nothing.
     *
     * @param path  the key path, at least one key
     * @param value plain data; {@code null} is stored as an explicit YAML {@code null}
     * @throws IllegalArgumentException if {@code value} is not plain data (the message names the key path
     *                                  and the class), the path is empty, or the path and value together nest
     *                                  deeper than the 100 levels a load accepts
     */
    public void set(List<String> path, Object value) {
        requireKeys(path);
        Object copy = PlainData.copy(value);
        PlainData.requirePlain(path, copy);
        if (path.size() + PlainData.depth(copy) > NESTING_DEPTH_LIMIT) {
            throw new IllegalArgumentException("Config value at key path " + PlainData.describePath(path) + " would nest"
                    + " deeper than " + NESTING_DEPTH_LIMIT + " levels, which no config file may (the next load refuses it)");
        }
        if (root == null) {
            root = new MappingNode(Tag.MAP, new ArrayList<NodeTuple>(), DumperOptions.FlowStyle.BLOCK);
        }
        ConfigDocumentNodes nodes = nodes();
        MappingNode mapping = root;
        Map<String, Object> plainMapping = plain;
        List<MappingNode> parents = new ArrayList<>();
        for (int i = 0; i < path.size() - 1; i++) {
            parents.add(mapping);
            int at = indexOf(mapping, path.get(i));
            Node before = at < 0 ? null : mapping.getValue().get(at).getValueNode();
            mapping = childMapping(mapping, path.get(i), plainMapping.get(path.get(i)));
            if (writtenWithNoValue(before)) {
                nodes.recordExpansion(parents, path.subList(0, i + 1), mapping);
            }
            plainMapping = childPlainMapping(plainMapping, path.get(i));
        }
        String last = path.get(path.size() - 1);
        int index = indexOf(mapping, last);
        if (index < 0) {
            mapping.getValue().add(new NodeTuple(representer().represent(last), newNode(copy)));
            keyConstructor.positions.appended(mapping, last);
            modified = true;
        } else if (!plainMapping.containsKey(last) || !PlainData.plainEquals(plainMapping.get(last), copy)) {
            NodeTuple old = mapping.getValue().get(index);
            Node updated = nodes.updateValue(old, plainMapping.get(last), copy);
            mapping.getValue().set(index, new NodeTuple(old.getKeyNode(), updated));
            if (writtenWithNoValue(old.getValueNode()) && isBlockCollection(updated)) {
                // A key left with no value written whole as a section or a list (#620 sweep): its comment stays the key's.
                moveInLineCommentsToKey(updated, old.getKeyNode());
                if (updated instanceof MappingNode) {
                    parents.add(mapping);
                    nodes.recordExpansion(parents, path, (MappingNode) updated);
                }
            }
            modified = true;
        }
        plainMapping.put(last, copy);
    }

    /**
     * Removes the key at {@code path} together with its own comment lines.
     *
     * @param path the key path
     * @return whether a key was removed
     */
    public boolean remove(List<String> path) {
        requireKeys(path);
        return removeEntries(path.subList(0, path.size() - 1), Collections.singleton(path.getLast()));
    }

    /** Removes the named entries in one tuple pass, preserving section end comments. */
    @ApiStatus.Internal
    public boolean removeEntries(List<String> parent, Set<String> names) {
        if (!(valueAt(parent) instanceof Map<?, ?> values) || !values.keySet().removeAll(names)) { return false; }
        MappingNode mapping = findMapping(parent);
        if (mapping != null) {
            removeTuples(mapping, tuple -> !Tag.MERGE.equals(tuple.getKeyNode().getTag())
                    && names.contains(keyIdentity(tuple.getKeyNode())));
            keyConstructor.positions.invalidate(mapping);
        }
        modified = true;
        return true;
    }

    /**
     * Returns the comment lines directly above the key at {@code path}: each line's text after {@code #}
     * with one leading space removed, and {@code null} for a blank line. The file header is not part of the
     * first key's comment.
     *
     * @param path the key path
     * @return the lines, empty when the key has no comment or does not exist
     */
    public List<String> blockComment(List<String> path) {
        requireKeys(path);
        Node key = findKey(path);
        List<String> result = new ArrayList<>();
        if (key == null || key.getBlockComments() == null) {
            return result;
        }
        for (CommentLine line : key.getBlockComments()) {
            if (line.getCommentType() == CommentType.BLANK_LINE) {
                result.add(null);
            } else {
                String text = line.getValue();
                result.add(text.startsWith(" ") ? text.substring(1) : text);
            }
        }
        return result;
    }

    /**
     * Returns the comment lines directly above the key at {@code path} in the byte form they are written in: for a
     * line at the key's own column, {@code "#"} followed by everything after the {@code #} up to the line break
     * (a framework line reads {@code "# " + text}, or {@code "#"} for an empty line); {@code null} for a blank line.
     * A line at any other column is reported as {@code "@<offset>|#..."}, which never equals a line the framework
     * writes, since the framework writes a key's comment at the key's column. A line added in memory (it has no
     * position yet) is reported as it will be written. The file header is not part of the first key's comment.
     * <p>
     * The framework identifies its own comment lines on this form (17-64 review round 1 R1-02): a line holding the
     * framework's text in any other byte form was written by an operator.
     *
     * @param path the key path
     * @return the lines, empty when the key has no comment or does not exist
     */
    public List<String> blockCommentAsWritten(List<String> path) {
        requireKeys(path);
        Node key = findKey(path);
        List<String> result = new ArrayList<>();
        if (key == null || key.getBlockComments() == null) {
            return result;
        }
        int keyColumn = key.getStartMark() == null ? -1 : key.getStartMark().getColumn();
        for (CommentLine line : key.getBlockComments()) {
            if (line.getCommentType() == CommentType.BLANK_LINE) {
                result.add(null);
                continue;
            }
            int offset = keyColumn < 0 || line.getStartMark() == null ? 0 : line.getStartMark().getColumn() - keyColumn;
            result.add((offset == 0 ? "" : "@" + offset + "|") + "#" + line.getValue());
        }
        return result;
    }

    /**
     * Replaces the comment of the key at {@code path} - the only way the framework writes a comment. Blank
     * lines directly above the comment are kept; the comment lines themselves are replaced by {@code lines}.
     * Each line is split at every YAML line break ({@code \r\n}, {@code \r}, {@code \n}, U+0085, U+2028,
     * U+2029) and characters YAML does not allow in a stream are dropped; a {@code null} line is a blank line.
     *
     * @param path  the key path of an existing key
     * @param lines the new comment text, one element per line (an empty list removes the comment)
     * @throws IllegalArgumentException if no key exists at {@code path}
     */
    public void setFrameworkComment(List<String> path, List<String> lines) {
        requireKeys(path);
        Node key = findKey(path);
        if (key == null) {
            throw new IllegalArgumentException("No config key at key path " + PlainData.describePath(path));
        }
        List<CommentLine> result = new ArrayList<>();
        if (key.getBlockComments() != null) {
            for (CommentLine line : key.getBlockComments()) {
                if (line.getCommentType() != CommentType.BLANK_LINE) {
                    break;
                }
                result.add(line);
            }
        }
        result.addAll(frameworkLines(lines));
        if (!sameComments(result, key.getBlockComments())) {
            editedComments.add(List.copyOf(path));
            key.setBlockComments(result.isEmpty() ? null : result);
            modified = true;
        }
    }

    /**
     * Replaces only the last {@code owned} comment lines of the key at {@code path} - the run the framework
     * identified as its own comment - with {@code lines}, rendered and sanitized exactly as
     * {@link #setFrameworkComment(List, List)} renders them. With {@code owned} zero the lines are appended below
     * the key's existing comment.
     * <p>
     * <b>Why it cannot change an operator line.</b> Every comment line above the run - an operator's note, a blank
     * line, a framework comment the operator edited - is kept as the same comment object, in the same order, so it
     * renders byte for byte as before; only the run's own lines are dropped. The run may not include a blank line
     * and may not reach above the key's comment, so it can never take in a line the caller did not identify
     * (maintainer decision 2026-10-04, "only the framework's own comments are rewritten", #604).
     *
     * @param path  the key path of an existing key
     * @param owned how many of the key's last comment lines are the framework's (0 for none)
     * @param lines the new framework comment text, one element per line
     * @throws IllegalArgumentException if no key exists at {@code path}, or the run is negative, longer than the
     *                                  key's comment, or includes a blank line
     */
    public void replaceFrameworkComment(List<String> path, int owned, List<String> lines) {
        requireKeys(path);
        Node key = findKey(path);
        if (key == null) {
            throw new IllegalArgumentException("No config key at key path " + PlainData.describePath(path));
        }
        List<CommentLine> current = key.getBlockComments() == null
                ? Collections.<CommentLine>emptyList() : key.getBlockComments();
        int first = current.size() - owned;
        if (owned < 0 || first < 0) {
            throw new IllegalArgumentException("The framework comment run of key path " + PlainData.describePath(path)
                    + " is longer than the key's comment");
        }
        for (int i = first; i < current.size(); i++) {
            if (current.get(i).getCommentType() == CommentType.BLANK_LINE) {
                throw new IllegalArgumentException("The framework comment run of key path "
                        + PlainData.describePath(path) + " includes a blank line");
            }
        }
        List<CommentLine> result = new ArrayList<>(current.subList(0, first));
        result.addAll(frameworkLines(lines));
        if (!sameComments(result, key.getBlockComments())) {
            editedComments.add(List.copyOf(path));
            key.setBlockComments(result.isEmpty() ? null : result);
            modified = true;
        }
    }

    /** Replaces selected half-open ranges in the key's comment block, leaving all other comment objects intact. */
    @ApiStatus.Internal
    public void replaceFrameworkCommentRanges(List<String> path, Map<Integer, Integer> ranges, List<String> lines) {
        requireKeys(path);
        Node key = findKey(path);
        if (key == null) {
            throw new IllegalArgumentException("No config key at key path " + PlainData.describePath(path));
        }
        List<CommentLine> current = key.getBlockComments() == null ? List.of() : key.getBlockComments();
        List<CommentLine> result = new ArrayList<>();
        int keptFrom = 0;
        for (var range : new java.util.TreeMap<>(ranges).entrySet()) {
            int start = range.getKey();
            int end = range.getValue();
            if (start < keptFrom || end < start || end > current.size()
                    || current.subList(start, end).stream().anyMatch(line -> line.getCommentType() != CommentType.BLOCK)) {
                throw new IllegalArgumentException("Invalid framework comment range at " + PlainData.describePath(path));
            }
            result.addAll(current.subList(keptFrom, start));
            result.addAll(frameworkLines(lines));
            keptFrom = end;
        }
        result.addAll(current.subList(keptFrom, current.size()));
        if (!sameComments(result, key.getBlockComments())) {
            editedComments.add(List.copyOf(path));
            key.setBlockComments(result.isEmpty() ? null : result);
            modified = true;
        }
    }

    /** Source lines for a block range; null if it cannot be mapped to contiguous, non-blank comment lines. */
    List<Integer> commentSourceLines(List<String> path, int start, int end) {
        Node key = findKey(path);
        List<CommentLine> block = key == null ? null : key.getBlockComments();
        if (start == end) { return List.of(); }
        if (block == null || start < 0 || end <= start || end > block.size()) { return null; }
        return contiguousSourceLines(block.subList(start, end));
    }

    private static List<Integer> contiguousSourceLines(List<CommentLine> comments) {
        List<Integer> result = new ArrayList<>();
        for (CommentLine comment : comments) {
            if (comment.getCommentType() != CommentType.BLOCK || comment.getStartMark() == null) { return null; }
            int line = comment.getStartMark().getLine();
            if (!result.isEmpty() && line != result.getLast() + 1) { return null; }
            result.add(line);
        }
        return result;
    }

    /** The comment lines the framework writes for {@code lines}: split at YAML line breaks, made printable. */
    private static List<CommentLine> frameworkLines(List<String> lines) {
        List<CommentLine> result = new ArrayList<>();
        for (String line : lines) {
            if (line == null) {
                result.add(new CommentLine(null, null, "", CommentType.BLANK_LINE));
                continue;
            }
            for (String part : YAML_LINE_BREAK.split(line, -1)) {
                String text = printable(part);
                result.add(new CommentLine(null, null, text.isEmpty() ? "" : " " + text, CommentType.BLOCK));
            }
        }
        return result;
    }

    /**
     * Serializes the document in the file's own style.
     *
     * @return the file text
     */
    public String render() {
        boolean fromPlain = anchored && modified;
        ConfigDocumentNodes nodes = nodes();
        MappingNode out = fromPlain ? nodes.reRenderFromPlain(plain) : root;
        if (out == null) {
            return modified ? "" : source;
        }
        // The expansion comments are placed only on the document's own tree, never on a re-render from plain data.
        List<Runnable> undo = fromPlain ? Collections.<Runnable>emptyList() : nodes.placeExpansionComments();
        try {
            return new ConfigDocumentRenderer(source, style, anchored).renderFrom(out);
        } finally {
            for (int i = undo.size() - 1; i >= 0; i--) {
                undo.get(i).run();
            }
        }
    }

    private MappingNode childMapping(MappingNode mapping, String key, Object child) {
        int index = indexOf(mapping, key);
        if (index >= 0) {
            NodeTuple tuple = mapping.getValue().get(index);
            if (tuple.getValueNode() instanceof MappingNode existing && Tag.MAP.equals(existing.getTag())) {
                ConfigDocumentNodes.prepareForEntries(existing, tuple.getKeyNode());
                return existing;
            }
            MappingNode created = child instanceof Map ? (MappingNode) newNode(child)
                    : new MappingNode(Tag.MAP, new ArrayList<NodeTuple>(), DumperOptions.FlowStyle.BLOCK);
            carryComments(tuple.getValueNode(), created);
            if (writtenWithNoValue(tuple.getValueNode())) {
                // A section line left with no value that becomes a section again (#620): the comment after its colon is
                // the key's, where a block section keeps it - on the mapping the emitter could not write it.
                moveInLineCommentsToKey(created, tuple.getKeyNode());
            }
            retainDescendantEnds(tuple.getValueNode(), created);
            mapping.getValue().set(index, new NodeTuple(tuple.getKeyNode(), created));
            modified = true;
            return created;
        }
        MappingNode created = new MappingNode(Tag.MAP, new ArrayList<NodeTuple>(), DumperOptions.FlowStyle.BLOCK);
        mapping.getValue().add(new NodeTuple(representer().represent(key), created));
        keyConstructor.positions.appended(mapping, key);
        modified = true;
        return created;
    }

    /**
     * Whether the operator wrote no value at all for the key holding {@code value}: nothing after the colon but, at most,
     * a comment. That is an empty plain {@code null} scalar without a token of its own, so its start and end marks
     * coincide. A null written as {@code ~} or {@code null} in any case, or with a tag ({@code !!null},
     * {@code !<tag:yaml.org,2002:null>}, {@code !!null ''}), is the operator's explicit value (maintainer decision
     * 2026-10-06). A node built in memory has no marks and was not written by anyone, so it is not "no value" either.
     * <p>
     * The one answer to this question for the write gate ({@link OperatorFileWriter}, which expands only a key with no
     * value, #620) and for this document's own comment handling ({@link #set}, {@code ConfigDocumentNodes.merge}, {@code childMapping}):
     * gate-1 F1 of plan 17-75 found the two had separate predicates that disagreed on {@code !!null}.
     *
     * @param value a value node of a parsed document
     * @return whether the operator wrote no value for it
     */
    static boolean writtenWithNoValue(Node value) {
        if (!(value instanceof ScalarNode) || !Tag.NULL.equals(value.getTag())) {
            return false;
        }
        ScalarNode scalar = (ScalarNode) value;
        return scalar.getValue().isEmpty() && scalar.getScalarStyle() == DumperOptions.ScalarStyle.PLAIN
                && scalar.getStartMark() != null && scalar.getEndMark() != null
                && scalar.getStartMark().getIndex() == scalar.getEndMark().getIndex();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> childPlainMapping(Map<String, Object> mapping, String key) {
        Object child = mapping.get(key);
        if (child instanceof Map) {
            return (Map<String, Object>) child;
        }
        Map<String, Object> created = new LinkedHashMap<>();
        mapping.put(key, created);
        return created;
    }

    /** The mapping node at {@code path}, or {@code null}. The empty path selects the root. */
    private MappingNode findMapping(List<String> path) {
        MappingNode mapping = root;
        for (String key : path) {
            if (mapping == null) { return null; }
            int index = indexOf(mapping, key);
            Node value = index < 0 ? null : mapping.getValue().get(index).getValueNode();
            mapping = value instanceof MappingNode && Tag.MAP.equals(value.getTag()) ? (MappingNode) value : null;
        }
        return mapping;
    }

    /** A rename copies block comments above a key only. Retain a key with any other annotation. */
    @ApiStatus.Internal
    public boolean hasValueComments(List<String> path) {
        MappingNode mapping = findMapping(path.subList(0, path.size() - 1));
        int index = mapping == null ? -1 : indexOf(mapping, path.getLast());
        if (index < 0) { return true; }
        NodeTuple tuple = mapping.getValue().get(index);
        return annotated(tuple.getKeyNode(), false) || annotated(tuple.getValueNode(), true);
    }

    private static boolean annotated(Node node, boolean block) {
        if (block && node.getBlockComments() != null && !node.getBlockComments().isEmpty()
                || node.getInLineComments() != null && !node.getInLineComments().isEmpty()
                || node.getEndComments() != null && !node.getEndComments().isEmpty()) { return true; }
        if (node instanceof MappingNode map) {
            return map.getValue().stream().anyMatch(pair -> annotated(pair.getKeyNode(), true) || annotated(pair.getValueNode(), true));
        }
        return node instanceof SequenceNode list && list.getValue().stream().anyMatch(item -> annotated(item, true));
    }

    private Node findKey(List<String> path) {
        MappingNode mapping = findMapping(path.subList(0, path.size() - 1));
        int index = mapping == null ? -1 : indexOf(mapping, path.get(path.size() - 1));
        return index < 0 ? null : mapping.getValue().get(index).getKeyNode();
    }

    /** Returns the zero-based line of a list item comment that would move on a same-length write, or -1 if none. */
    int retainedListItemCommentLine(List<String> path, Object updated, List<String> lines) {
        MappingNode mapping = findMapping(path.subList(0, path.size() - 1));
        int index = mapping == null ? -1 : indexOf(mapping, path.get(path.size() - 1));
        return index < 0 ? -1 : retainedListItemCommentLine(mapping.getValue().get(index).getValueNode(), updated, lines);
    }

    private int retainedListItemCommentLine(Node original, Object updated, List<String> lines) {
        if (original instanceof MappingNode mapping && updated instanceof Map<?, ?> values) {
            for (NodeTuple tuple : mapping.getValue()) {
                int line = retainedListItemCommentLine(tuple.getValueNode(), values.get(keyIdentity(tuple.getKeyNode())), lines);
                if (line >= 0) { return line; }
            }
        } else if (original instanceof SequenceNode sequence && updated instanceof List<?> values
                && sequence.getFlowStyle() == DumperOptions.FlowStyle.BLOCK && sequence.getValue().size() == values.size()) {
            int dashColumn = sequence.getStartMark().getColumn();
            for (int index = 0; index < values.size(); index++) {
                Node item = sequence.getValue().get(index);
                int itemLine = item.getStartMark().getLine();
                int line = movedListItemCommentLine(item.getBlockComments(), itemLine, dashColumn, lines);
                if (line < 0 && item instanceof MappingNode itemMapping && !itemMapping.getValue().isEmpty()) {
                    line = movedListItemCommentLine(itemMapping.getValue().getFirst().getKeyNode().getBlockComments(),
                            itemLine, dashColumn, lines);
                }
                if (line < 0) { line = retainedListItemCommentLine(item, values.get(index), lines); }
                if (line >= 0) { return line; }
            }
        }
        return -1;
    }

    /** The emitter writes the first block comment on the dash line, even when it was on its own line in the source. */
    private static int movedListItemCommentLine(List<CommentLine> comments, int itemLine, int dashColumn,
            List<String> lines) {
        if (comments == null) { return -1; }
        String bareDash = " ".repeat(dashColumn) + "-";
        for (CommentLine comment : comments) {
            if (comment.getCommentType() != CommentType.BLOCK || comment.getStartMark() == null) { continue; }
            int commentLine = comment.getStartMark().getLine();
            if (!lines.get(commentLine).stripLeading().startsWith("#")) { continue; }
            if (commentLine > 0 && lines.get(commentLine - 1).stripTrailing().equals(bareDash)) { return commentLine; }
            for (int line = itemLine; line > commentLine; line--) {
                if (lines.get(line).startsWith("-", dashColumn)) { return commentLine; }
            }
        }
        return -1;
    }

    private int indexOf(MappingNode mapping, String key) {
        return ConfigDocumentNodes.indexOf(keyConstructor, mapping, key);
    }

    private String keyIdentity(Node keyNode) {
        return ConfigDocumentNodes.keyIdentity(keyConstructor, keyNode);
    }

    private ConfigDocumentNodes nodes() {
        return new ConfigDocumentNodes(keyConstructor, root, expansions);
    }

    private static boolean sameComments(List<CommentLine> a, List<CommentLine> b) {
        List<CommentLine> left = a == null ? Collections.<CommentLine>emptyList() : a;
        List<CommentLine> right = b == null ? Collections.<CommentLine>emptyList() : b;
        if (left.size() != right.size()) {
            return false;
        }
        for (int i = 0; i < left.size(); i++) {
            if (left.get(i).getCommentType() != right.get(i).getCommentType()
                    || !left.get(i).getValue().equals(right.get(i).getValue())) {
                return false;
            }
        }
        return true;
    }

    private static void requireKeys(List<String> path) {
        if (path.isEmpty()) {
            throw new IllegalArgumentException("A config key path needs at least one key");
        }
    }

    private static boolean hasAnchors(Node node, Set<Node> seen) {
        if (!seen.add(node)) {
            return true;
        }
        if (node.getAnchor() != null) {
            return true;
        }
        if (node instanceof MappingNode) {
            for (NodeTuple tuple : ((MappingNode) node).getValue()) {
                if (Tag.MERGE.equals(tuple.getKeyNode().getTag()) || hasAnchors(tuple.getKeyNode(), seen)
                        || hasAnchors(tuple.getValueNode(), seen)) {
                    return true;
                }
            }
        } else if (node instanceof SequenceNode) {
            for (Node element : ((SequenceNode) node).getValue()) {
                if (hasAnchors(element, seen)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Keeps the characters YAML allows in a stream (the YAML 1.1 printable set, tab included). */
    private static String printable(String text) {
        StringBuilder result = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); ) {
            int c = text.codePointAt(i);
            if (c == '\t' || c >= 0x20 && c <= 0x7E || c == 0x85 || c >= 0xA0 && c <= 0xD7FF
                    || c >= 0xE000 && c <= 0xFFFD || c >= 0x10000 && c <= 0x10FFFF) {
                result.appendCodePoint(c);
            }
            i += Character.charCount(c);
        }
        return result.toString();
    }

    static String sha256(byte[] bytes) {
        try {
            StringBuilder hex = new StringBuilder(64);
            for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes)) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required of every Java platform", e);
        }
    }

    static Node compose(String text) throws ConfigParseException {
        try (Reader reader = new UnicodeReader(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)))) {
            return new Yaml(new NodeConstructor(), representer(), DocumentStyle.defaults().dumperOptions(), loaderOptions())
                    .compose(reader);
        } catch (YAMLException e) {
            throw new ConfigParseException(e.getMessage(), e);
        } catch (IOException e) {
            throw new ConfigParseException(String.valueOf(e.getMessage()), e);
        }
    }

    static LoaderOptions loaderOptions() {
        LoaderOptions options = new LoaderOptions();
        options.setProcessComments(true);
        options.setMaxAliasesForCollections(Integer.MAX_VALUE);
        options.setCodePointLimit(Integer.MAX_VALUE);
        options.setNestingDepthLimit(NESTING_DEPTH_LIMIT);
        return options;
    }

    static Representer representer() {
        return new PlainRepresenter(DocumentStyle.defaults().dumperOptions());
    }

    /** A {@link SafeConstructor} that constructs single nodes and flattens merge keys on request. */
    static final class NodeConstructor extends SafeConstructor {

        final ConfigDocumentNodes.KeyPositions positions = new ConfigDocumentNodes.KeyPositions(
                key -> ConfigDocumentNodes.keyIdentity(this, key));

        NodeConstructor() {
            super(loaderOptions());
        }

        Object construct(Node node) {
            return constructObject(node);
        }

        void flatten(MappingNode node) {
            flattenMapping(node);
        }
    }

    /**
     * Builds new nodes for plain values. The plain-data boundary has already refused every type a
     * {@link Representer} would write as a Java bean, so no class tag can be produced.
     */
    private static final class PlainRepresenter extends Representer {

        PlainRepresenter(DumperOptions options) {
            super(options);
            // SnakeYAML 2.1 and older leave this unset unless a Yaml object sets it; see the snakeyaml-floor-fixtures in pom.xml.
            setDefaultScalarStyle(options.getDefaultScalarStyle());
            setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        }
    }

    /** Builds the plain-data view of a composed tree with Bukkit's key and value rules. */
    private static final class PlainReader {

        private final NodeConstructor constructor = new NodeConstructor();
        private final Set<Node> path = Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>());

        private final Map<List<String>, Map.Entry<String, String>> unquoted = new LinkedHashMap<>();
        private final List<String> at = new ArrayList<>();
        private final Set<String> aliases = new HashSet<>();
        private final int[] written;

        PlainReader(String anchoredText) {
            // Marks count code points in the stream after UnicodeReader consumes the BOM.
            String text = anchoredText.startsWith("\uFEFF") ? anchoredText.substring(1) : anchoredText;
            written = text.isEmpty() ? null : text.codePoints().toArray();
            if (written != null) {
                for (var event : new Yaml(loaderOptions()).parse(new StringReader(text))) {
                    if (event instanceof AliasEvent alias) { aliases.add(alias.getAnchor()); }
                }
            }
        }

        Map<String, Object> readMapping(MappingNode node) {
            enter(node);
            try {
                constructor.flatten(node);
                Map<String, Object> result = new LinkedHashMap<>();
                for (NodeTuple tuple : node.getValue()) {
                    String key = String.valueOf(constructor.construct(tuple.getKeyNode()));
                    result.put(key, readAt(key, tuple.getValueNode()));
                }
                return result;
            } finally {
                path.remove(node);
            }
        }

        private Object readAt(String key, Node node) {
            at.add(key);
            try { return read(node); }
            finally { at.removeLast(); }
        }

        private Object read(Node node) {
            if (node instanceof MappingNode && Tag.MAP.equals(node.getTag())) {
                return readMapping((MappingNode) node);
            }
            if (node instanceof SequenceNode && Tag.SEQ.equals(node.getTag())) {
                enter(node);
                try {
                    List<Object> result = new ArrayList<>();
                    for (Node element : ((SequenceNode) node).getValue()) {
                        result.add(readAt(Integer.toString(result.size()), element));
                    }
                    return result;
                } finally {
                    path.remove(node);
                }
            }
            Object value = constructor.construct(node);
            if (node instanceof ScalarNode scalar) { noteReading(scalar, value); }
            return value;
        }

        private void noteReading(ScalarNode node, Object value) {
            var style = node.getScalarStyle();
            String read = value == null ? "" : String.valueOf(value);
            if (node.getAnchor() != null && !aliases.contains(node.getAnchor())
                    && style != DumperOptions.ScalarStyle.LITERAL && style != DumperOptions.ScalarStyle.FOLDED) {
                int start = node.getStartMark().getIndex();
                String raw = new String(written, start, node.getEndMark().getIndex() - start);
                unquoted.put(List.copyOf(at), Map.entry(raw.replaceAll("\\s*\\R\\s*", " "), read));
            } else if (style == DumperOptions.ScalarStyle.PLAIN && (value instanceof Number || value instanceof Boolean)
                    && !read.equals(node.getValue())) {
                unquoted.put(List.copyOf(at), Map.entry(node.getValue(), read));
            }
        }

        private void enter(Node node) {
            if (path.size() >= NESTING_DEPTH_LIMIT) {
                throw new YAMLException("Config nesting depth exceeds " + NESTING_DEPTH_LIMIT + " after alias expansion");
            }
            if (!path.add(node)) {
                throw new YAMLException("A recursive alias refers to its own collection " + node.getStartMark());
            }
        }
    }
}
