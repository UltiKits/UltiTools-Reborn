package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** An immutable, stateless composition of other nodes. The same component can be nested or reused.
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
