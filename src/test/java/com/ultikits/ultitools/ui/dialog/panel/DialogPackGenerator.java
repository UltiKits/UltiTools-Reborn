package com.ultikits.ultitools.ui.dialog.panel;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Build tool only. Bind the release downloads to the plugin whose runtime generates their hashes. */
public final class DialogPackGenerator {
    private DialogPackGenerator() {}

    public static void main(String[] args) throws IOException, NoSuchAlgorithmException {
        Path output = Path.of(args[0]);
        Path metadata = Files.createDirectories(Path.of(args[1], "META-INF"));
        write(output, metadata, PanelPack.FILE_NAME, PanelPack.generate());
        write(output, metadata, ControlDelivery.FILE_NAME, ControlDelivery.pack());
    }

    private static void write(Path output, Path metadata, String name, PanelPack pack)
            throws IOException, NoSuchAlgorithmException {
        byte[] bytes = pack.bytes();
        Files.write(output.resolve(name), bytes);
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        Files.writeString(metadata.resolve(name + ".sha256"), digest);
    }
}
