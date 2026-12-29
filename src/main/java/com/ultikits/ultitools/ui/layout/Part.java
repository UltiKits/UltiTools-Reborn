package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** Associates a component's enum with its callback state, e.g.
 * {@code enum BadgePart implements Part<Boolean> { BACKGROUND, MARK }}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public interface Part<S> {}
