/**
 * Internal chest rendering, event routing and pure gesture decoders. The listener checks the displayed grid
 * for storage bindings before allowing an outside cursor drop. Bound slot drops never reach the engine;
 * player storage slot drops remain vanilla. See {@link com.ultikits.ultitools.ui.TransferPolicy} for the
 * click and drag decision table.
 */
@org.jetbrains.annotations.ApiStatus.Internal
package com.ultikits.ultitools.ui.chest;
