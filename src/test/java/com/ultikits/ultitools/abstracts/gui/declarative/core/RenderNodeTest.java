package com.ultikits.ultitools.abstracts.gui.declarative.core;

import com.ultikits.ultitools.item.ItemSpec;
import com.ultikits.ultitools.ui.BindingMode;
import com.ultikits.ultitools.ui.GridAction;
import com.ultikits.ultitools.ui.GridItem;
import com.ultikits.ultitools.ui.SlotBinding;
import com.ultikits.ultitools.ui.SlotContainer;
import net.kyori.adventure.key.Key;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Timeout(30)
public class RenderNodeTest {
    private static GridItem item(String material) { return GridItem.of(ItemSpec.builder(Key.key("minecraft", material)).build()); }
    private static SlotBinding binding() {
        SlotContainer container = mock(SlotContainer.class);
        when(container.size()).thenReturn(9);
        return new SlotBinding(container, 2, BindingMode.VIEW);
    }
    @Test void testRenderNodeCreation() {
        SlotKey key = SlotKey.of("test");
        RenderNode node = new RenderNode(key, 10);
        assertThat(node.getKey()).isEqualTo(key);
        assertThat(node.getSlotIndex()).isEqualTo(10);
        assertThat(node.getItem()).isNull();
        assertThat(node.getBinding()).isNull();
        assertThat(node.isLeaf()).isTrue();
    }
    @Test void testRenderNodeWithIcon() {
        GridItem icon = item("diamond");
        RenderNode node = new RenderNode(null, 5, icon);
        assertThat(node.getSlotIndex()).isEqualTo(5);
        assertThat(node.getItem()).isSameAs(icon);
    }
    @Test void rejectsSecondParentUntilChildIsRemoved() {
        RenderNode first = new RenderNode(null, -1);
        RenderNode second = new RenderNode(null, -1);
        RenderNode child = new RenderNode(null, 1);
        first.addChild(child);

        assertThatExceptionOfType(IllegalStateException.class).isThrownBy(() -> second.addChild(child));
        assertThat(second.getChildren()).isEmpty();
        assertThat(first.getChildren()).singleElement().isSameAs(child);
        assertThat(child.getParent()).isSameAs(first);

        first.removeChild(child);
        assertThat(first.getChildren()).isEmpty();
        assertThat(child.getParent()).isNull();
        second.addChild(child);
        assertThat(child.getParent()).isSameAs(second);
    }
    @Test void rejectsSecondParentUntilChildrenAreCleared() {
        RenderNode first = new RenderNode(null, -1);
        RenderNode second = new RenderNode(null, -1);
        RenderNode child = new RenderNode(null, 1);
        first.addChild(child);

        assertThatExceptionOfType(IllegalStateException.class).isThrownBy(() -> second.addChild(child));
        assertThat(child.getParent()).isSameAs(first);
        first.clearChildren();
        assertThat(second.getChildren()).isEmpty();
        assertThat(child.getParent()).isNull();
        second.addChild(child);
        assertThat(second.getChildren()).singleElement().isSameAs(child);
        assertThat(child.getParent()).isSameAs(second);
    }
    @Test void rejectsDuplicateAttachmentToTheSameParent() {
        RenderNode parent = new RenderNode(null, -1);
        RenderNode child = new RenderNode(null, 1);
        parent.addChild(child);

        assertThatExceptionOfType(IllegalStateException.class).isThrownBy(() -> parent.addChild(child));
        parent.removeChild(child);
        assertThat(parent.getChildren()).isEmpty();
        assertThat(child.getParent()).isNull();
    }
    @Test void testChildManagement() {
        RenderNode parent = new RenderNode(SlotKey.of("parent"), -1);
        RenderNode a = new RenderNode(SlotKey.of("a"), 1);
        RenderNode b = new RenderNode(SlotKey.of("b"), 2);
        assertThat(parent.isLeaf()).isTrue();
        assertThat(parent.isContainer()).isFalse();
        parent.addChild(a); parent.addChild(b);
        assertThat(parent.isLeaf()).isFalse();
        assertThat(parent.isContainer()).isTrue();
        assertThat(parent.getChildren()).containsExactly(a, b);
        assertThat(a.getParent()).isSameAs(parent);
        assertThat(b.getParent()).isSameAs(parent);
        assertThatExceptionOfType(UnsupportedOperationException.class).isThrownBy(() -> parent.getChildren().clear());
    }
    @Test void rejectsSelfAttachment() {
        RenderNode node = new RenderNode(null, -1);

        assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> node.addChild(node))
                .withMessageContaining("cycle");
        assertThat(node.getParent()).isNull();
        assertThat(node.getChildren()).isEmpty();
    }
    @Test void rejectsAncestorAttachment() {
        RenderNode root = new RenderNode(null, -1);
        RenderNode branch = new RenderNode(null, -1);
        RenderNode leaf = new RenderNode(null, 1, item("stone"));
        root.addChild(branch);
        branch.addChild(leaf);

        assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> leaf.addChild(root))
                .withMessageContaining("cycle");
        assertThat(root.getParent()).isNull();
        assertThat(root.getChildren()).singleElement().isSameAs(branch);
        assertThat(branch.getParent()).isSameAs(root);
        assertThat(branch.getChildren()).singleElement().isSameAs(leaf);
        assertThat(leaf.getParent()).isSameAs(branch);
        assertThat(leaf.getChildren()).isEmpty();
        assertThat(root.getAllLeaves()).singleElement().isSameAs(leaf);
        assertThat(root.calculateSlotCount()).isOne();
    }
    @Test void allowsReattachmentAfterClearingEqualSiblings() {
        RenderNode parent = new RenderNode(null, -1);
        RenderNode first = new RenderNode(null, -1);
        RenderNode second = new RenderNode(null, -1);
        parent.addChild(first);
        parent.addChild(second);

        parent.removeChild(second);
        parent.clearChildren();
        first.addChild(parent);

        assertThat(first.getParent()).isNull();
        assertThat(parent.getParent()).isSameAs(first);
        assertThat(first.getAllLeaves()).singleElement().isSameAs(parent);
    }
    @Test void keepsEqualSiblingAttachedWhenRemovingAnother() {
        RenderNode parent = new RenderNode(null, -1);
        RenderNode first = new RenderNode(null, -1);
        RenderNode second = new RenderNode(null, -1);
        parent.addChild(first);
        parent.addChild(second);

        parent.removeChild(second);

        assertThat(parent.getChildren()).singleElement().isSameAs(first);
        assertThat(first.getParent()).isSameAs(parent);
        assertThat(second.getParent()).isNull();
        assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> first.addChild(parent));
    }
    @Test void testRemoveChild() {
        RenderNode parent = new RenderNode(null, -1);
        RenderNode child = new RenderNode(null, 1);
        parent.addChild(child); parent.removeChild(child);
        assertThat(parent.getChildren()).isEmpty();
        assertThat(child.getParent()).isNull();
    }
    @Test void removeChildDetachesOnlyTheRequestedInstance() {
        RenderNode parent = new RenderNode(null, -1);
        RenderNode keyed = new RenderNode(SlotKey.of("a"), -1);
        RenderNode first = new RenderNode(null, -1);
        RenderNode second = new RenderNode(null, -1);
        parent.addChild(keyed);
        parent.addChild(first);
        parent.addChild(second);

        parent.removeChild(second);

        assertThat(parent.getChildren()).hasSize(2);
        assertThat(parent.getChildren().get(0)).isSameAs(keyed);
        assertThat(parent.getChildren().get(1)).isSameAs(first);
        assertThat(keyed.getParent()).isSameAs(parent);
        assertThat(first.getParent()).isSameAs(parent);
        assertThat(second.getParent()).isNull();
    }
    @Test void removeChildIgnoresAnEqualChildOfAnotherParent() {
        RenderNode parent = new RenderNode(null, -1);
        RenderNode other = new RenderNode(null, -1);
        RenderNode child = new RenderNode(null, 1);
        RenderNode foreign = new RenderNode(null, 1);
        parent.addChild(child);
        other.addChild(foreign);

        parent.removeChild(foreign);

        assertThat(foreign.getParent()).isSameAs(other);
        assertThat(parent.getChildren()).singleElement().isSameAs(child);
    }
    @Test void testClearChildren() {
        RenderNode parent = new RenderNode(null, -1);
        RenderNode a = new RenderNode(null, 1);
        RenderNode b = new RenderNode(null, 2);
        parent.addChild(a); parent.addChild(b); parent.clearChildren();
        assertThat(parent.getChildren()).isEmpty();
        assertThat(a.getParent()).isNull();
        assertThat(b.getParent()).isNull();
    }
    @Test void testGetAllLeaves() {
        RenderNode root = new RenderNode(null, -1);
        RenderNode branch = new RenderNode(null, -1);
        RenderNode a = new RenderNode(SlotKey.of("a"), 1);
        RenderNode b = new RenderNode(SlotKey.of("b"), 2);
        root.addChild(a); root.addChild(branch); branch.addChild(b);
        assertThat(root.getAllLeaves()).containsExactly(a, b);
    }
    @Test void testCalculateSlotCount() {
        RenderNode root = new RenderNode(null, -1);
        RenderNode bound = new RenderNode(null, 2);
        bound.setBinding(binding());
        root.addChild(new RenderNode(null, 0, item("stone")));
        root.addChild(new RenderNode(null, 1)); root.addChild(bound);
        assertThat(root.calculateSlotCount()).isEqualTo(2);
        assertThat(new RenderNode(null, 1).calculateSlotCount()).isZero();
    }
    @Test void testMetadata() {
        RenderNode node = new RenderNode(null, 0);
        node.setMetadata("key", "value");
        assertThat(node.getMetadata("key")).isEqualTo("value");
        node.setMetadata("key", null);
        assertThat(node.getMetadata("key")).isNull();
    }
    @Test void testCopy() {
        GridAction action = click -> { /* action identity must survive a node snapshot */ };
        RenderNode original = new RenderNode(SlotKey.of("original"), 10,
                GridItem.of(ItemSpec.builder(Key.key("minecraft:gold_ingot")).build(), action));
        original.setMetadata("meta", "value");
        original.addChild(new RenderNode(null, 1));
        RenderNode copy = original.copy();
        assertThat(copy.getKey()).isEqualTo(original.getKey());
        assertThat(copy.getSlotIndex()).isEqualTo(10);
        assertThat(copy.getItem().action()).contains(action);
        assertThat(copy.getMetadata("meta")).isEqualTo("value");
        assertThat(copy.getChildren()).isEmpty();
        assertThat(copy.getParent()).isNull();
    }
    @Test void testCopyIsIndependentOfLaterMutationOnTheOriginal() {
        RenderNode original = new RenderNode(SlotKey.of("original"), 0, item("diamond"));
        original.setMetadata("meta", "before");
        RenderNode copy = original.copy();
        original.setItem(item("gold_ingot")); original.setSlotIndex(5); original.setMetadata("meta", "after");
        assertThat(copy.getItem()).isEqualTo(item("diamond"));
        assertThat(copy.getSlotIndex()).isZero();
        assertThat(copy.getMetadata("meta")).isEqualTo("before");
        original.setBinding(binding());
        RenderNode boundCopy = original.copy();
        original.setBinding(null);
        assertThat(boundCopy.getBinding()).isNotNull();
        assertThat(boundCopy.getItem()).isNull();
    }
    @Test void itemAndBindingSettersAreMutuallyExclusive() {
        RenderNode node = new RenderNode(null, 0, item("stone"));
        SlotBinding binding = binding();
        node.setBinding(binding);
        assertThat(node.getItem()).isNull(); assertThat(node.getBinding()).isSameAs(binding);
        node.setItem(item("diamond"));
        assertThat(node.getBinding()).isNull(); assertThat(node.getItem()).isEqualTo(item("diamond"));
        node.setItem(null);
        assertThat(node.calculateSlotCount()).isZero();
    }
    @Test void testEquality() {
        SlotKey key = SlotKey.of("same");
        RenderNode a = new RenderNode(key, 1);
        RenderNode b = new RenderNode(key, 2);
        RenderNode c = new RenderNode(null, 1);
        assertThat(a).isEqualTo(b).isNotEqualTo(c).isEqualTo(a).isNotEqualTo(null).isNotEqualTo("node");
        assertThat(a.hashCode()).isEqualTo(b.hashCode());
        assertThat(c).isNotEqualTo(a).isEqualTo(new RenderNode(null, 1));
        assertThat(c.hashCode()).isEqualTo(1);
        assertThat(a).isNotEqualTo(new RenderNode(SlotKey.of("different"), 1));
        assertThat(c).isNotEqualTo(new RenderNode(null, 2));
        assertThat(a.toString()).contains("same", "slot=1");
        assertThat(c.toString()).contains("key=null");
    }
}
