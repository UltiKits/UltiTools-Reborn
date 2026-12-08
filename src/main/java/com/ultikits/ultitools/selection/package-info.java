/**
 * Lazy selections over players, entities and chunks, plus live handles for single objects.
 *
 * <p>{@link com.ultikits.ultitools.selection.Players},
 * {@link com.ultikits.ultitools.selection.Entities} and
 * {@link com.ultikits.ultitools.selection.Chunks} are the entry points. They return
 * {@link com.ultikits.ultitools.selection.LiveSelection} instances, which re-query on every
 * terminal operation and must run on the Paper server thread. Use
 * {@link com.ultikits.ultitools.selection.Selection#snapshot()} to capture the current result for
 * later use on another thread.
 *
 * <p>{@link com.ultikits.ultitools.selection.PlayerHandle} and
 * {@link com.ultikits.ultitools.selection.EntityHandle} are separate from selections: they are
 * live references resolved by UUID and expose properties and actions for one object.
 */
@org.jetbrains.annotations.NotNullByDefault
package com.ultikits.ultitools.selection;
