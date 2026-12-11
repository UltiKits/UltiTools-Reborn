package com.ultikits.ultitools.config.document;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.comments.CommentLine;
import org.yaml.snakeyaml.comments.CommentType;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;

/** The comment placements adjusted on read (see the {@link ConfigDocument} class description). */
final class ConfigDocumentCommentPlacement {

    @SuppressWarnings("PMD.UnnecessaryConstructor") // Static-only utility must not expose construction.
    private ConfigDocumentCommentPlacement() {
    }

    static void adjust(MappingNode root) {
        splitHeader(root);
        reclaimAfterBlockScalars(root, root, null, Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>()));
        relocate(root, Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>()));
    }

    /**
     * #592: SnakeYAML 2.2's scanner reads every comment line with a column above 0 that follows a multi-line block
     * scalar ({@code |} or {@code >}) as an in-line comment of that scalar, which the emitter then writes at column
     * 0 - and the key below reads as uncommented. Each such line (any in-line comment starting on a line after the
     * scalar's own first line; a comment on the indicator line, {@code |- # note}, is the key's and is untouched)
     * is given back, as a block comment with its original position, to the node that follows it in the file: the
     * next key or list item at the same level, or for the last value of a section the next one further out, or
     * for the last value of the document the document's end. That is exactly where SnakeYAML puts a comment after
     * a plain value, so {@link #relocate} then applies the same deeper-indentation rule to both.
     *
     * @param node      the node to walk
     * @param root      the document's top-level mapping (receives the lines after the document's last value)
     * @param following the node read right after {@code node}'s subtree, {@code null} at the end of the document
     * @param seen      nodes already walked (an alias is walked once)
     */
    private static void reclaimAfterBlockScalars(Node node, MappingNode root, Node following, Set<Node> seen) {
        if (!seen.add(node)) {
            return;
        }
        if (node instanceof ScalarNode) {
            reclaim((ScalarNode) node, root, following);
        } else if (node instanceof MappingNode) {
            List<NodeTuple> tuples = ((MappingNode) node).getValue();
            for (int i = 0; i < tuples.size(); i++) {
                reclaimAfterBlockScalars(tuples.get(i).getValueNode(), root,
                        i + 1 < tuples.size() ? tuples.get(i + 1).getKeyNode() : following, seen);
            }
        } else if (node instanceof SequenceNode) {
            List<Node> elements = ((SequenceNode) node).getValue();
            for (int i = 0; i < elements.size(); i++) {
                reclaimAfterBlockScalars(elements.get(i), root, i + 1 < elements.size() ? elements.get(i + 1) : following, seen);
            }
        }
    }

    private static void reclaim(ScalarNode scalar, MappingNode root, Node following) {
        if (!isBlockScalar(scalar) || scalar.getInLineComments() == null) {
            return;
        }
        List<CommentLine> keep = new ArrayList<>();
        List<CommentLine> moved = new ArrayList<>();
        for (CommentLine line : scalar.getInLineComments()) {
            if (line.getStartMark() != null && line.getStartMark().getLine() > scalar.getStartMark().getLine()) {
                moved.add(new CommentLine(line.getStartMark(), line.getEndMark(), line.getValue(), CommentType.BLOCK));
            } else {
                keep.add(line);
            }
        }
        if (moved.isEmpty()) {
            return;
        }
        scalar.setInLineComments(keep.isEmpty() ? null : keep);
        if (following == null) {
            root.setEndComments(prepend(moved, root.getEndComments()));
        } else {
            following.setBlockComments(prepend(moved, following.getBlockComments()));
        }
    }

    private static boolean isBlockScalar(ScalarNode scalar) {
        return scalar.getStartMark() != null && (scalar.getScalarStyle() == DumperOptions.ScalarStyle.LITERAL
                || scalar.getScalarStyle() == DumperOptions.ScalarStyle.FOLDED);
    }

    /** {@code first} followed by {@code rest} (which may be {@code null}). */
    private static List<CommentLine> prepend(List<CommentLine> first, List<CommentLine> rest) {
        if (rest != null) {
            first.addAll(rest);
        }
        return first;
    }

    /** Bukkit's {@code adjustNodeComments}: the first key's comments up to the last blank line are the header. */
    private static void splitHeader(MappingNode root) {
        if ((root.getBlockComments() != null && !root.getBlockComments().isEmpty()) || root.getValue().isEmpty()) {
            return;
        }
        Node first = root.getValue().get(0).getKeyNode();
        List<CommentLine> comments = first.getBlockComments();
        if (comments == null) {
            return;
        }
        int lastBlank = -1;
        for (int i = 0; i < comments.size(); i++) {
            if (comments.get(i).getCommentType() == CommentType.BLANK_LINE) {
                lastBlank = i;
            }
        }
        if (lastBlank >= 0) {
            root.setBlockComments(new ArrayList<>(comments.subList(0, lastBlank + 1)));
            first.setBlockComments(new ArrayList<>(comments.subList(lastBlank + 1, comments.size())));
        }
    }

    private static void relocate(Node node, Set<Node> seen) {
        if (!seen.add(node)) {
            return;
        }
        if (node instanceof MappingNode) {
            List<NodeTuple> tuples = ((MappingNode) node).getValue();
            for (int i = 0; i < tuples.size(); i++) {
                if (i > 0) {
                    Node key = tuples.get(i).getKeyNode();
                    key.setBlockComments(moveTrailing(key.getBlockComments(), column(key), tuples.get(i - 1).getValueNode()));
                }
                relocate(tuples.get(i).getValueNode(), seen);
            }
            if (!tuples.isEmpty()) {
                node.setEndComments(moveTrailing(node.getEndComments(), contentColumn(node), tuples.get(tuples.size() - 1).getValueNode()));
            }
        } else if (node instanceof SequenceNode) {
            for (Node element : ((SequenceNode) node).getValue()) {
                relocate(element, seen);
            }
        }
    }

    /**
     * Moves the leading comment lines indented deeper than {@code ownColumn} to the end of the deepest
     * block mapping in {@code previous} whose keys start at the line's column, and returns the lines that
     * stay. A moved line is attached to the end of that mapping's last value: SnakeYAML's emitter writes
     * comments that follow a value at the indentation of the mapping holding it.
     */
    private static List<CommentLine> moveTrailing(List<CommentLine> comments, int ownColumn, Node previous) {
        if (comments == null || ownColumn < 0) {
            return comments;
        }
        int moved = 0;
        while (moved < comments.size()) {
            CommentLine line = comments.get(moved);
            if (line.getCommentType() != CommentType.BLOCK || line.getStartMark() == null
                    || line.getStartMark().getColumn() <= ownColumn) {
                break;
            }
            MappingNode section = sectionAt(previous, line.getStartMark().getColumn());
            if (section == null) {
                break;
            }
            Node target = section.getValue().get(section.getValue().size() - 1).getValueNode();
            List<CommentLine> end = target.getEndComments() == null
                    ? new ArrayList<CommentLine>() : new ArrayList<>(target.getEndComments());
            end.add(line);
            target.setEndComments(end);
            moved++;
        }
        return moved == 0 ? comments : new ArrayList<>(comments.subList(moved, comments.size()));
    }

    /** The block mapping along the last-child chain of {@code node} whose keys start at {@code column}. */
    private static MappingNode sectionAt(Node node, int column) {
        Node current = node;
        while (current instanceof MappingNode || current instanceof SequenceNode) {
            if (current instanceof MappingNode) {
                int content = contentColumn(current);
                if (content < 0 || content > column) {
                    return null;
                }
                if (content == column) {
                    return (MappingNode) current;
                }
            }
            current = lastChild(current);
        }
        return null;
    }

    private static int contentColumn(Node node) {
        if (node instanceof MappingNode && ((MappingNode) node).getFlowStyle() != DumperOptions.FlowStyle.FLOW
                && !((MappingNode) node).getValue().isEmpty()) {
            return column(((MappingNode) node).getValue().get(0).getKeyNode());
        }
        return -1;
    }

    private static Node lastChild(Node node) {
        if (node instanceof MappingNode) {
            List<NodeTuple> tuples = ((MappingNode) node).getValue();
            return tuples.isEmpty() ? null : tuples.get(tuples.size() - 1).getValueNode();
        }
        List<Node> elements = ((SequenceNode) node).getValue();
        return elements.isEmpty() || ((SequenceNode) node).getFlowStyle() == DumperOptions.FlowStyle.FLOW
                ? null : elements.get(elements.size() - 1);
    }

    private static int column(Node node) {
        return node.getStartMark() == null ? -1 : node.getStartMark().getColumn();
    }
}
