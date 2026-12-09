/**
 * Lazy selections over players, entities and chunks, plus live handles for single objects.
 *
 * <p>{@link com.ultikits.ultitools.selection.Players},
 * {@link com.ultikits.ultitools.selection.Entities} and
 * {@link com.ultikits.ultitools.selection.Chunks} are the entry points. Terminal operations on
 * a {@link com.ultikits.ultitools.selection.LiveSelection} re-query and must be called on the
 * thread that owns the queried worlds and entities; on Paper this is the server thread. Use
 * {@link com.ultikits.ultitools.selection.Selection#snapshot()} on that thread to capture the
 * current result for later use on another thread.
 *
 * <p>{@link com.ultikits.ultitools.selection.PlayerHandle} and
 * {@link com.ultikits.ultitools.selection.EntityHandle} are separate from selections: they are
 * live references resolved by UUID and follow the same ownership rule when reading or writing
 * the underlying object.
 *
 * <p>The framework does not currently declare Folia support; if it does in the future, only
 * the implementation will be relaxed, not this thread-ownership contract.
 */
@org.jetbrains.annotations.NotNullByDefault
package com.ultikits.ultitools.selection;
