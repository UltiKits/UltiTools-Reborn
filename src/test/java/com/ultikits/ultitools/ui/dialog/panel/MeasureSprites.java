package com.ultikits.ultitools.ui.dialog.panel;

import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipFile;

/** Run on the same 26.3 client JAR as MeasureFont. Store names only, never client textures. */
final class MeasureSprites {
    public static void main(String[] args) throws Exception {
        try (var jar = new ZipFile(args[0])) {
            var names = new TreeMap<String, String>();
            for (String type : List.of("block", "item")) {
                String prefix = "assets/minecraft/textures/" + type + "/";
                jar.stream().map(java.util.zip.ZipEntry::getName)
                        .filter(n -> n.startsWith(prefix) && n.endsWith(".png"))
                        .map(n -> n.substring(prefix.length(), n.length()-4))
                        .filter(n -> !n.contains("/"))
                        .forEach(name -> names.put(name, type));
            }
            Files.writeString(Path.of(args[1]), String.join("\n",
                    names.entrySet().stream().map(e -> e.getKey()+"="+e.getValue()).toList())+"\n");
        }
    }
}
