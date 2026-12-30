package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.Objects;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** An immutable button or section trigger. The ID doubles as the stable click key by default.
 * Keep keys unique across the page and change the key when the action changes meaning.
 * Example: {@code var item = GroupItem.of("a", Text.plain("Details"), "a").key("faq.a");}
 * @since 7.15.0 */
@ApiStatus.Experimental
public final class GroupItem<A> {
    private final String id;
    private final Text label;
    private final A action;
    private final String key;
    private final Text hint;

    private GroupItem(String id, Text label, A action, String key, Text hint) {
        if (id.isBlank()) throw new IllegalArgumentException("GroupItem.id must be nonblank");
        this.id = id;
        this.label = Objects.requireNonNull(label);
        this.action = action;
        this.key = TargetKeys.checkedKey(Objects.requireNonNull(key));
        this.hint = hint;
    }

    /** Pass a null action to disable the trigger.
     * @since 7.15.0 */
    @ApiStatus.Experimental public static <A> GroupItem<A> of(String id, Text label, @Nullable A action) {
        return new GroupItem<>(id,label,action,id,null);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public GroupItem<A> key(String value) {
        return new GroupItem<>(id,label,action,value,hint);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public GroupItem<A> hint(Text value) {
        return new GroupItem<>(id,label,action,key,Objects.requireNonNull(value));
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public String id() { return id; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public Text label() { return label; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public @Nullable A action() { return action; }

    String key() { return key; }

    Text name(BuildScope scope) {
        return DataLabels.singleName(scope,label);
    }

    Node<A> plain(BuildScope scope, String marker) {
        var title = name(scope);
        var text = Text.literal(Component.text(marker).append(scope.resolve().apply(title)));
        return target(title,Node.text(text));
    }

    Node<A> target(Text title, Node<A> child) {
        if (action != null) return Node.target(title,action,child).key(key).hint(hint);
        return hint == null ? child : Node.hover(title,hint,child).key(key);
    }
}
