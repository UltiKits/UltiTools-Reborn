package com.ultikits.ultitools.buildtools;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/** Test-only direct binary-reference checks. Never loads or executes server or framework classes. */
final class RuntimeApiGuard {
    private RuntimeApiGuard() {
    }

    static Map<String, byte[]> jarClasses(Path path) throws IOException {
        Map<String, byte[]> classes = new HashMap<>();
        try (JarFile jar = new JarFile(path.toFile())) {
            for (JarEntry entry : jar.stream().filter(item -> !item.isDirectory() && item.getName().endsWith(".class")).toList()) {
                try (InputStream input = jar.getInputStream(entry)) {
                    classes.put(entry.getName(), input.readAllBytes());
                }
            }
        }
        return classes;
    }

    static Set<String> platformReferences(Map<String, byte[]> classes) {
        Set<String> references = new TreeSet<>();
        for (Map.Entry<String, byte[]> entry : classes.entrySet()) {
            // ISO-8859-1 maps bytes one-to-one; names in a class constant pool are ASCII.
            String bytes = new String(entry.getValue(), StandardCharsets.ISO_8859_1);
            if (bytes.contains("net/kyori/adventure/platform") || bytes.contains("net.kyori.adventure.platform")) {
                references.add(entry.getKey());
            }
        }
        return references;
    }
}
