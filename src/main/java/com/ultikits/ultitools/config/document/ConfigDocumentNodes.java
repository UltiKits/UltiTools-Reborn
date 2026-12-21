package com.ultikits.ultitools.config.document;

import static com.ultikits.ultitools.config.document.ConfigDocument.representer;
import static com.ultikits.ultitools.config.document.ConfigDocument.writtenWithNoValue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.comments.CommentLine;
import org.yaml.snakeyaml.comments.CommentType;
import org.yaml.snakeyaml.nodes.AnchorNode;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;
import org.yaml.snakeyaml.nodes.Tag;

final class ConfigDocumentNodes {

    private final ConfigDocument.NodeConstructor keyConstructor;
    private final MappingNode root;
    private final List<Expansion> expansions;

    ConfigDocumentNodes(ConfigDocument.NodeConstructor keyConstructor, MappingNode root, List<Expansion> expansions) {
        this.keyConstructor = keyConstructor;
        this.root = root;
        this.expansions = expansions;
    }

    /** An empty map needs braces on disk. Keeping them for the first entry would put later edits
     * on a line shared with an unowned key. A block mapping emits the inline comment on its key. */
    static void prepareForEntries(MappingNode mapping, Node key) {
        if (mapping.getValue().isEmpty() && mapping.getFlowStyle() == DumperOptions.FlowStyle.FLOW) {
            mapping.setFlowStyle(DumperOptions.FlowStyle.BLOCK);
            moveInLineCommentsToKey(mapping, key);
        }
    }

    Node updateValue(NodeTuple tuple, Object oldPlain, Object value) {
        if (value instanceof Map<?, ?> entries && !entries.isEmpty() && tuple.getValueNode() instanceof MappingNode old) {
            prepareForEntries(old, tuple.getKeyNode());
        }
        return update(tuple.getValueNode(), oldPlain, value);
    }

    @SuppressWarnings("PMD.NPathComplexity") // Node updates preserve type, whole-key order, aliases and comment ownership independently.
    private Node update(Node old, Object oldPlain, Object value) {
        if (value instanceof Map && oldPlain instanceof Map && old instanceof MappingNode && Tag.MAP.equals(old.getTag())) {
            merge((MappingNode) old, (Map<?, ?>) oldPlain, (Map<?, ?>) value);
            return old;
        }
        if (value instanceof List && oldPlain instanceof List && old instanceof SequenceNode && Tag.SEQ.equals(old.getTag())
                && ((List<?>) value).size() == ((List<?>) oldPlain).size()
                && ((SequenceNode) old).getValue().size() == ((List<?>) value).size()) {
            List<Node> elements = ((SequenceNode) old).getValue();
            List<?> oldList = (List<?>) oldPlain;
            List<?> newList = (List<?>) value;
            for (int i = 0; i < newList.size(); i++) {
                if (!PlainData.plainEquals(oldList.get(i), newList.get(i))) {
                    elements.set(i, update(elements.get(i), oldList.get(i), newList.get(i)));
                }
            }
            return old;
        }
        Node created = newNode(value);
        if (created instanceof SequenceNode && old instanceof SequenceNode) {
            ((SequenceNode) created).setFlowStyle(((SequenceNode) old).getFlowStyle());
        } else if (created instanceof MappingNode && old instanceof MappingNode) {
            ((MappingNode) created).setFlowStyle(((MappingNode) old).getFlowStyle());
        } else if (created instanceof ScalarNode && old instanceof ScalarNode && value instanceof String
                && oldPlain instanceof String) {
            ScalarNode scalar = (ScalarNode) created;
            created = new ScalarNode(scalar.getTag(), scalar.getValue(), null, null, ((ScalarNode) old).getScalarStyle());
        }
        carryComments(old, created);
        retainDescendantEnds(old, created);
        return created;
    }

    private void merge(MappingNode old, Map<?, ?> oldPlain, Map<?, ?> value) {
        List<NodeTuple> tuples = old.getValue();
        removeTuples(old, tuple -> !Tag.MERGE.equals(tuple.getKeyNode().getTag())
                && !value.containsKey(keyIdentity(keyConstructor, tuple.getKeyNode())));
        keyConstructor.positions.invalidate(old);
        for (Map.Entry<?, ?> entry : value.entrySet()) {
            String key = (String) entry.getKey();
            int index = indexOf(keyConstructor, old, key);
            if (index < 0) {
                tuples.add(new NodeTuple(representer().represent(key), newNode(entry.getValue())));
                keyConstructor.positions.appended(old, key);
            } else if (!oldPlain.containsKey(key) || !PlainData.plainEquals(oldPlain.get(key), entry.getValue())) {
                NodeTuple tuple = tuples.get(index);
                Node updated = updateValue(tuple, oldPlain.get(key), entry.getValue());
                if (writtenWithNoValue(tuple.getValueNode()) && isBlockCollection(updated)) {
                    // As in set: a key left with no value keeps the comment after its colon (#620 sweep).
                    moveInLineCommentsToKey(updated, tuple.getKeyNode());
                }
                tuples.set(index, new NodeTuple(tuple.getKeyNode(), updated));
            }
        }
    }

    static Node newNode(Object plainValue) {
        return representer().represent(PlainData.copy(plainValue));
    }

    static void moveInLineCommentsToKey(Node from, Node key) {
        List<CommentLine> moved = from.getInLineComments();
        if (moved == null || moved.isEmpty()) {
            return;
        }
        List<CommentLine> onKey = key.getInLineComments() == null
                ? new ArrayList<CommentLine>() : new ArrayList<>(key.getInLineComments());
        onKey.addAll(moved);
        key.setInLineComments(onKey);
        from.setInLineComments(null);
    }

    static boolean isBlockCollection(Node node) {
        return node instanceof MappingNode && ((MappingNode) node).getFlowStyle() != DumperOptions.FlowStyle.FLOW
                || node instanceof SequenceNode && ((SequenceNode) node).getFlowStyle() != DumperOptions.FlowStyle.FLOW;
    }

    /**
     * Records a section left with no value that this document made a section again ({@code keys} is its key path,
     * {@code parents} the mappings holding each of those keys, from the top level), together with the comment lines
     * indented under its line in the file - the lines a commented-out child leaves (#620). The reader attached them, as
     * SnakeYAML does, to the next key in the file (or to the end of the document), where an unchanged render writes them
     * at that key's column; they are the leading block comment lines of that key that start below the section line and
     * at a column deeper than the section key.
     */
    @SuppressWarnings("PMD.NPathComplexity") // Finding the next key in file order and the run under the line are separate walks.
    void recordExpansion(List<MappingNode> parents, List<String> keys, MappingNode section) {
        MappingNode parent = parents.get(keys.size() - 1);
        int at = indexOf(keyConstructor, parent, keys.get(keys.size() - 1));
        Node key = at < 0 ? null : parent.getValue().get(at).getKeyNode();
        if (key == null || key.getStartMark() == null) {
            return;
        }
        Node holder = null;
        for (int level = keys.size() - 1; level >= 0 && holder == null; level--) {
            List<NodeTuple> tuples = parents.get(level).getValue();
            int index = indexOf(keyConstructor, parents.get(level), keys.get(level));
            if (index >= 0 && index + 1 < tuples.size()) {
                holder = tuples.get(index + 1).getKeyNode();
            }
        }
        List<CommentLine> held = holder == null ? root.getEndComments() : holder.getBlockComments();
        List<CommentLine> under = new ArrayList<>();
        for (CommentLine line : held == null ? Collections.<CommentLine>emptyList() : held) {
            if (line.getCommentType() != CommentType.BLOCK || line.getStartMark() == null
                    || line.getStartMark().getLine() <= key.getStartMark().getLine()
                    || line.getStartMark().getColumn() <= key.getStartMark().getColumn()) {
                break;
            }
            under.add(line);
        }
        if (!under.isEmpty()) {
            expansions.add(new Expansion(parent, section, holder, under));
        }
    }

    /**
     * For a render only: moves each recorded run of comment lines indented under an expanded section to the end of the
     * section's last value - where the reader puts such lines once the section holds keys, and where the emitter writes
     * them at the section's own indentation, byte for byte as the operator wrote them when their column is that one - and
     * returns how to undo it, so the document's comments stay as read (the write gate's comment ownership is computed on
     * them). A run is moved only while the section is still in the tree, holds keys, and the next key still starts with
     * exactly those lines.
     */
    List<Runnable> placeExpansionComments() {
        List<Runnable> undo = new ArrayList<>();
        for (Expansion expansion : expansions) {
            List<NodeTuple> children = expansion.section.getValue();
            List<CommentLine> held = expansion.holder == null ? root.getEndComments() : expansion.holder.getBlockComments();
            if (children.isEmpty() || !holdsAsValue(expansion.parent, expansion.section)
                    || !startsWithSame(held, expansion.lines)) {
                continue;
            }
            List<CommentLine> rest = new ArrayList<>(held.subList(expansion.lines.size(), held.size()));
            setHeldComments(expansion.holder, rest.isEmpty() ? null : rest);
            Node target = children.get(children.size() - 1).getValueNode();
            List<CommentLine> ends = target.getEndComments() == null
                    ? new ArrayList<CommentLine>() : new ArrayList<>(target.getEndComments());
            ends.addAll(expansion.lines);
            target.setEndComments(ends);
            undo.add(() -> {
                setHeldComments(expansion.holder, held);
                // Rendering may have replaced the value node (a multi-line string re-quoted), carrying its comments.
                List<NodeTuple> now = expansion.section.getValue();
                Node last = now.get(now.size() - 1).getValueNode();
                List<CommentLine> kept = new ArrayList<>();
                for (CommentLine line : last.getEndComments() == null
                        ? Collections.<CommentLine>emptyList() : last.getEndComments()) {
                    if (!containsSame(expansion.lines, line)) {
                        kept.add(line);
                    }
                }
                last.setEndComments(kept.isEmpty() ? null : kept);
            });
        }
        return undo;
    }

    private void setHeldComments(Node holder, List<CommentLine> lines) {
        if (holder == null) {
            root.setEndComments(lines);
        } else {
            holder.setBlockComments(lines);
        }
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals") // Node identity is the point: the very node, not an equal one.
    private static boolean holdsAsValue(MappingNode parent, Node value) {
        for (NodeTuple tuple : parent.getValue()) {
            if (tuple.getValueNode() == value) {
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals") // The same comment objects the reader attached, not equal text.
    private static boolean startsWithSame(List<CommentLine> lines, List<CommentLine> prefix) {
        if (lines == null || lines.size() < prefix.size()) {
            return false;
        }
        for (int i = 0; i < prefix.size(); i++) {
            if (lines.get(i) != prefix.get(i)) {
                return false;
            }
        }
        return true;
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals") // The same comment objects the reader attached, not equal text.
    private static boolean containsSame(List<CommentLine> lines, CommentLine line) {
        for (CommentLine each : lines) {
            if (each == line) {
                return true;
            }
        }
        return false;
    }

    /** A section left with no value that a {@link ConfigDocument#set} made a section again, and the comment lines indented under it. */
    static final class Expansion {
        private final MappingNode parent;
        private final MappingNode section;
        /** The key whose block comments hold the lines, or {@code null} for the end of the document. */
        private final Node holder;
        private final List<CommentLine> lines;

        Expansion(MappingNode parent, MappingNode section, Node holder, List<CommentLine> lines) {
            this.parent = parent;
            this.section = section;
            this.holder = holder;
            this.lines = lines;
        }
    }

    /** Index of the last tuple whose key identity equals {@code key} (the last duplicate wins, as on read). */
    static int indexOf(ConfigDocument.NodeConstructor keyConstructor, MappingNode mapping, String key) {
        return keyConstructor.positions.indexOf(mapping, key);
    }

    /** One document or verification tree. Last duplicate wins and YAML merge keys do not own a position. */
    static final class KeyPositions {
        private final Map<MappingNode, Map<String, Integer>> positions = new IdentityHashMap<>();
        private final java.util.function.Function<Node, String> identity;

        KeyPositions(java.util.function.Function<Node, String> identity) {
            this.identity = identity;
        }

        int indexOf(MappingNode mapping, String key) {
            return positions.computeIfAbsent(mapping, this::index).getOrDefault(key, -1);
        }

        private Map<String, Integer> index(MappingNode mapping) {
            Map<String, Integer> keys = new HashMap<>();
            List<NodeTuple> tuples = mapping.getValue();
            for (int i = 0; i < tuples.size(); i++) {
                Node key = tuples.get(i).getKeyNode();
                if (!Tag.MERGE.equals(key.getTag())) { keys.put(identity.apply(key), i); }
            }
            return keys;
        }

        void appended(MappingNode mapping, String key) {
            var keys = positions.get(mapping);
            if (keys != null) { keys.put(key, mapping.getValue().size() - 1); }
        }

        void invalidate(MappingNode mapping) { positions.remove(mapping); }
    }

    static String keyIdentity(ConfigDocument.NodeConstructor keyConstructor, Node keyNode) {
        return String.valueOf(keyConstructor.construct(keyNode));
    }

    MappingNode reRenderFromPlain(Map<String, Object> plain) {
        MappingNode fresh = (MappingNode) newNode(plain);
        if (root != null) {
            transplantNode(root, fresh, Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>()));
            claimCommentOccurrences(fresh, Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>()),
                    Collections.newSetFromMap(new IdentityHashMap<CommentLine, Boolean>()));
        }
        return fresh;
    }

    /** Carries all comment positions and the collection presentation that makes them emit correctly. */
    private void transplantNode(Node from, Node to, Set<Node> retained) {
        carryComments(from, to);
        retained.add(from);
        if (from instanceof MappingNode && to instanceof MappingNode) {
            ((MappingNode) to).setFlowStyle(((MappingNode) from).getFlowStyle());
            transplantComments((MappingNode) from, (MappingNode) to, retained);
        } else if (from instanceof SequenceNode && to instanceof SequenceNode) {
            ((SequenceNode) to).setFlowStyle(((SequenceNode) from).getFlowStyle());
            List<Node> old = ((SequenceNode) from).getValue();
            List<Node> fresh = ((SequenceNode) to).getValue();
            for (int i = 0; i < Math.min(old.size(), fresh.size()); i++) {
                transplantNode(old.get(i), fresh.get(i), retained);
            }
            List<CommentLine> ends = new ArrayList<>();
            for (int i = fresh.size(); i < old.size(); i++) {
                collectEnds(old.get(i), ends, retained);
            }
            prependEnds(to, ends);
        } else {
            List<CommentLine> ends = new ArrayList<>();
            collectDescendantEnds(from, ends, retained);
            prependEnds(to, ends);
        }
    }

    private void transplantComments(MappingNode from, MappingNode to, Set<Node> retained) {
        Set<NodeTuple> matched = Collections.newSetFromMap(new IdentityHashMap<NodeTuple, Boolean>());
        for (NodeTuple tuple : to.getValue()) {
            int index = indexOf(keyConstructor, from, keyIdentity(keyConstructor, tuple.getKeyNode()));
            if (index < 0) {
                continue;
            }
            NodeTuple original = from.getValue().get(index);
            matched.add(original);
            transplantNode(original.getKeyNode(), tuple.getKeyNode(), retained);
            transplantNode(original.getValueNode(), tuple.getValueNode(), retained);
        }
        List<CommentLine> ends = new ArrayList<>();
        for (NodeTuple tuple : from.getValue()) {
            if (!matched.contains(tuple)) {
                collectEnds(tuple.getKeyNode(), ends, retained);
                collectEnds(tuple.getValueNode(), ends, retained);
            }
        }
        appendMappingEnds(to, ends);
    }

    /** Every tuple deletion uses the same post-order preservation of section end comments. */
    static void removeTuples(MappingNode mapping, java.util.function.Predicate<NodeTuple> removed) {
        List<NodeTuple> dropped = new ArrayList<>();
        mapping.getValue().removeIf(tuple -> {
            if (!removed.test(tuple)) {
                return false;
            }
            dropped.add(tuple);
            return true;
        });
        List<CommentLine> ends = new ArrayList<>();
        Set<Node> seen = Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>());
        for (NodeTuple tuple : dropped) {
            collectEnds(tuple.getKeyNode(), ends, seen);
            collectEnds(tuple.getValueNode(), ends, seen);
        }
        appendMappingEnds(mapping, ends);
    }

    static void retainDescendantEnds(Node from, Node to) {
        List<CommentLine> ends = new ArrayList<>();
        Set<Node> seen = Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>());
        seen.add(from);
        collectDescendantEnds(from, ends, seen);
        prependEnds(to, ends);
    }

    private static void collectDescendantEnds(Node node, List<CommentLine> ends, Set<Node> seen) {
        if (node instanceof MappingNode) {
            for (NodeTuple tuple : ((MappingNode) node).getValue()) {
                collectEnds(tuple.getKeyNode(), ends, seen);
                collectEnds(tuple.getValueNode(), ends, seen);
            }
        } else if (node instanceof SequenceNode) {
            for (Node element : ((SequenceNode) node).getValue()) {
                collectEnds(element, ends, seen);
            }
        } else if (node instanceof AnchorNode) {
            collectEnds(((AnchorNode) node).getRealNode(), ends, seen);
        }
    }

    private static void collectEnds(Node node, List<CommentLine> ends, Set<Node> seen) {
        if (!seen.add(node)) {
            return;
        }
        collectDescendantEnds(node, ends, seen);
        if (node.getEndComments() != null) {
            ends.addAll(node.getEndComments());
        }
    }

    private static void appendMappingEnds(MappingNode mapping, List<CommentLine> ends) {
        if (ends.isEmpty()) {
            return;
        }
        if (mapping.getValue().isEmpty()) {
            prependEnds(mapping, ends);
        } else {
            Node recipient = mapping.getValue().get(mapping.getValue().size() - 1).getValueNode();
            List<CommentLine> comments = recipient.getEndComments() == null
                    ? new ArrayList<CommentLine>() : new ArrayList<>(recipient.getEndComments());
            comments.addAll(ends);
            recipient.setEndComments(comments);
        }
    }

    private static void prependEnds(Node recipient, List<CommentLine> ends) {
        if (!ends.isEmpty()) {
            List<CommentLine> comments = new ArrayList<>(ends);
            if (recipient.getEndComments() != null) {
                comments.addAll(recipient.getEndComments());
            }
            recipient.setEndComments(comments);
        }
    }

    /** An expanded alias may carry the same physical comment object to several fresh nodes. */
    private static void claimCommentOccurrences(Node node, Set<Node> seen, Set<CommentLine> claimed) {
        if (!seen.add(node)) {
            return;
        }
        node.setBlockComments(unclaimedComments(node.getBlockComments(), claimed));
        node.setInLineComments(unclaimedComments(node.getInLineComments(), claimed));
        if (node instanceof MappingNode) {
            for (NodeTuple tuple : ((MappingNode) node).getValue()) {
                claimCommentOccurrences(tuple.getKeyNode(), seen, claimed);
                claimCommentOccurrences(tuple.getValueNode(), seen, claimed);
            }
        } else if (node instanceof SequenceNode) {
            for (Node element : ((SequenceNode) node).getValue()) {
                claimCommentOccurrences(element, seen, claimed);
            }
        } else if (node instanceof AnchorNode) {
            claimCommentOccurrences(((AnchorNode) node).getRealNode(), seen, claimed);
        }
        node.setEndComments(unclaimedComments(node.getEndComments(), claimed));
    }

    private static List<CommentLine> unclaimedComments(List<CommentLine> comments, Set<CommentLine> claimed) {
        if (comments == null) {
            return null;
        }
        List<CommentLine> result = new ArrayList<>();
        for (CommentLine line : comments) {
            if (claimed.add(line)) {
                result.add(line);
            }
        }
        return result.isEmpty() ? null : result;
    }

    static void carryComments(Node from, Node to) {
        to.setBlockComments(from.getBlockComments());
        to.setInLineComments(from.getInLineComments());
        to.setEndComments(from.getEndComments());
    }
}
