package com.ultikits.ultitools.ui.dialog.panel;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PanelTest {
    @Test void reproducible() throws Exception {
        var pack = PanelPack.generate();
        assertArrayEquals(pack.bytes(), PanelPack.generate().bytes());
        assertTrue(pack.bytes().length < 1_000_000);
        assertEquals(Map.of(1, "29760126efd01a85fc3b77f609271cb60eef6670").get(PanelPack.VERSION), pack.sha1());
        java.nio.file.Files.write(java.nio.file.Path.of("target", PanelPack.FILE_NAME), pack.bytes());
    }
}
