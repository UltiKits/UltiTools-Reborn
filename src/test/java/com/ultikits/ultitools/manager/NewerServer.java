package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.tools.ToolProvider;

/**
 * Compiles modules against a server and an UltiTools that have more than the ones in the tests, as an author does who
 * builds for a newer version. The additional classes and members are only there for the compiler.
 */
final class NewerServer {
    private static final List<String> ADDITIONS = List.of("""
            package org.bukkit;
            public class Note {
                public static final Note LATER = null;
                public Note(String later) { }
                public Note(int note) { }
                public boolean isLater() { return true; }
                public byte getId() { return 0; }
            }
            """, """
            package org.bukkit;
            public class LaterThing { public static void use() { } public static class Part { } }
            """, """
            package org.bukkit;
            public abstract class LaterBase { public void inherited() { } }
            """, """
            package org.bukkit;
            public interface LaterRole { }
            """, """
            package org.bukkit;
            public enum GameMode { CREATIVE, SURVIVAL, LATER }
            """, """
            package com.ultikits.ultitools.api;
            public class LaterService { public static void use() { } }
            """, """
            package net.milkbowl.vault.later;
            public class OptionalBase { public void optional() { } }
            """);
    private static final Pattern NAME = Pattern.compile("package ([\\w.]+);.*?(?:class|interface|record|enum) (\\w+)", Pattern.DOTALL);

    private NewerServer() { }

    /** @return the class files by their path in a JAR */
    static Map<String, byte[]> compile(Path work, String... sources) throws IOException {
        Path folder = Files.createTempDirectory(work, "compile");
        Path server = compile(folder.resolve("server"), ADDITIONS, System.getProperty("java.class.path"));
        Path module = compile(folder.resolve("module"), List.of(sources),
                server + File.pathSeparator + System.getProperty("java.class.path"));
        var classes = new TreeMap<String, byte[]>();
        try (Stream<Path> files = Files.walk(module)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".class")).toList()) {
                classes.put(module.relativize(file).toString().replace(File.separatorChar, '/'), Files.readAllBytes(file));
            }
        }
        return classes;
    }

    private static Path compile(Path folder, List<String> sources, String classPath) throws IOException {
        Path classes = Files.createDirectories(folder.resolve("classes"));
        List<String> arguments = new java.util.ArrayList<>(List.of("-proc:none", "-nowarn", "-implicit:none", "--release", "21",
                "-classpath", classPath, "-d", classes.toString()));
        for (String source : sources) {
            var name = NAME.matcher(source);
            assertThat(name.find()).isTrue();
            Path file = folder.resolve("sources").resolve(name.group(1).replace('.', '/')).resolve(name.group(2) + ".java");
            Files.createDirectories(file.getParent());
            arguments.add(Files.writeString(file, source).toString());
        }
        int result = ToolProvider.getSystemJavaCompiler().run(null, null, null, arguments.toArray(String[]::new));
        assertThat(result).as("javac exit status").isZero();
        return classes;
    }
}
