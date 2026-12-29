package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/**
 * One optional image pack per module or connected plugin. On the server thread in
 * {@code registerSelf()} use {@code getBeanRegistry().getBean(DialogImages.class)}.
 * After {@code UltiToolsAPI.connect(this)} use {@code UltiToolsAPI.getBeanRegistry(this).getBean(DialogImages.class)}.
 * Generation runs on the main thread during enable and takes longer with more total pixels.
 * Call one method once at startup. Invalid packs log a warning and leave images unavailable.
 * @since 7.15.0
 */
@ApiStatus.Experimental
public interface DialogImages {
    /** Build the ZIP from dialog-images/*.png and dialog-images/background/*.png in this JAR.
     * Upload the logged file unchanged, then replace this call with {@link #offer}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    void generate();

    /** Register the public HTTPS download and its 40-digit hexadecimal SHA-1 after local generation.
     * Clients contact the host directly. Never put secrets in the URL.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    void offer(String httpsUrl, String sha1);
}
