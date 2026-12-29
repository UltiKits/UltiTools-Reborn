package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/**
 * One optional image pack per module or connected plugin. On the server thread in
 * {@code registerSelf()} use {@code getBeanRegistry().getBean(DialogImages.class)}.
 * After {@code UltiToolsAPI.connect(this)} use {@code UltiToolsAPI.getBeanRegistry(this).getBean(DialogImages.class)}.
 * Generation runs on the main thread during enable and takes longer with more total pixels.
 * Call one method once at startup. Later calls warn once and have no effect.
 * A single invalid PNG prevents generation of the entire pack. Check the warning for details.
 *
 * <p>Use 1 to 32 static PNGs with unique paths matching {@code (background/)?[a-z0-9_-]{1,48}\.png}
 * under {@code dialog-images/}. Inline images may be up to 288x162 pixels and backgrounds up
 * to 1024x1024. All images together may contain at most 450,000 pixels. Each file and the
 * generated ZIP may be up to 2,000,000 bytes each, with at most 4,000,000 input bytes in total.
 *
 * <p>The pack may contain up to 128 tiles (256x256 inline, 85x85 background, clipped at edges).
 * Each tile counts at least seven rows toward the 2,000,000 glyph-pixel budget. Inline tiles
 * count nine times for vertical alignment, leaving room for at most 222,222 inline pixels
 * before padding or backgrounds. The 512 bitmap provider slots accommodate nine per inline
 * tile (at most 56 such tiles) or one per background tile.
 * On the vanilla 26.3 client, each bitmap provider costs about 19 KB regardless of image
 * dimensions. At the limit this is about 10 MB per pack or 80 MB for eight packs,
 * excluding pixel data and other resources.
 * Gray values are preserved and 16-bit samples use the high byte.
 * @since 7.15.0
 */
@ApiStatus.Experimental
@ApiStatus.NonExtendable
public interface DialogImages {
    /** Build the ZIP from dialog-images/*.png and dialog-images/background/*.png in this JAR.
     * Upload the logged file unchanged, then replace this call with {@link #offer}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    void generate();

    /** Register the public HTTPS download and its 40-digit hexadecimal SHA-1 after local generation.
     * Clients contact the host directly. Never put secrets in the URL.
     * Use at most 2,048 characters both before and after ASCII encoding. Omit user info and
     * fragments. Explicit ports must be in the range 1 to 65535.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    void offer(String httpsUrl, String sha1);
}
