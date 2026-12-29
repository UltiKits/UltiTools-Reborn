package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** An immutable, stateless composition of other nodes. The same component can be nested or reused.
 * Receives the local width and returns a tree measured under the same limits. Returning null
 * or nesting nodes more than 64 levels deep fails with the component path.
 * <pre>{@code
 * record Card<A>(int padding, Node<A> content) implements UiComponent<A> {
 *     public Node<A> build(BuildScope scope) {
 *         return Node.box(Style.builder().width(scope.defaultWidth()).padding(padding)
 *                 .fill(scope.theme().surface()).build(), content);
 *     }
 * }
 * var nested = new Card<>(4, new Card<>(2, Controls.button(Text.plain("Open"), "open")));
 * }</pre>
 * @since 7.15.0 */
@ApiStatus.Experimental
@FunctionalInterface
public non-sealed interface UiComponent<A> extends Node<A> {
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    Node<A> build(BuildScope scope);

    /** Used without the resource pack. Override to express graphics as text and named actions.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    default Node<A> buildPlain(BuildScope scope) { return build(scope); }
}
