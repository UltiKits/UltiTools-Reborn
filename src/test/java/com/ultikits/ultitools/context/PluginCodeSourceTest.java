package com.ultikits.ultitools.context;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.security.cert.Certificate;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import net.bytebuddy.ByteBuddy;
import net.bytebuddy.dynamic.loading.ClassLoadingStrategy;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PluginCodeSourceTest {

    @TempDir
    Path tempDir;

    @Test
    void enumeratesJarWithoutPackageDirectoryEntries() throws Exception {
        Path jar = createJar("plugin.jar", "a.b.PluginMain", "a.b.child.Component");
        try (URLClassLoader loader = loaderFor(jar)) {
            assertThat(loader.findResource("a/b")).isNull();
            Class<?> plugin = loader.loadClass("a.b.PluginMain");
            PluginCodeSource source = PluginCodeSource.resolve(plugin);

            assertThat(source.classNames("a.b")).containsExactlyInAnyOrder("a.b.PluginMain", "a.b.child.Component");
            assertThat(source.classNames("")).containsExactlyInAnyOrder("a.b.PluginMain", "a.b.child.Component");
            assertThat(source.classNames("missing")).isEmpty();
            assertThat(source.defines(plugin)).isTrue();
        }
    }

    @Test
    void isolatesSamePackageJarsOnASharedLoaderAndRejectsAShadowedClass() throws Exception {
        Path firstJar = createJar("first.jar", "a.b.FirstPlugin", "a.b.SharedComponent");
        Path secondJar = createJar("second.jar", "a.b.SecondPlugin", "a.b.SharedComponent");
        try (URLClassLoader loader = loaderFor(firstJar, secondJar)) {
            Class<?> firstPlugin = loader.loadClass("a.b.FirstPlugin");
            Class<?> secondPlugin = loader.loadClass("a.b.SecondPlugin");
            Class<?> sharedClass = loader.loadClass("a.b.SharedComponent");
            PluginCodeSource first = PluginCodeSource.resolve(firstPlugin);
            PluginCodeSource second = PluginCodeSource.resolve(secondPlugin);

            assertThat(first.classNames("a.b")).containsExactlyInAnyOrder("a.b.FirstPlugin", "a.b.SharedComponent");
            assertThat(second.classNames("a.b")).containsExactlyInAnyOrder("a.b.SecondPlugin", "a.b.SharedComponent");
            assertThat(first.defines(secondPlugin)).isFalse();
            assertThat(second.defines(firstPlugin)).isFalse();
            assertThat(first.defines(sharedClass)).isTrue();
            assertThat(second.defines(sharedClass)).isFalse();
        }
    }

    @Test
    void isolatesNestedPackagesAcrossJarsAndRespectsPackageBoundaries() throws Exception {
        Path outerJar = createJar("outer.jar", "a.b.OuterPlugin", "a.b.c.OuterComponent");
        Path innerJar = createJar("inner.jar", "a.b.c.InnerPlugin", "a.b.cx.PrefixOnly");
        try (URLClassLoader loader = loaderFor(outerJar, innerJar)) {
            PluginCodeSource outer = PluginCodeSource.resolve(loader.loadClass("a.b.OuterPlugin"));
            PluginCodeSource inner = PluginCodeSource.resolve(loader.loadClass("a.b.c.InnerPlugin"));

            assertThat(outer.classNames("a.b")).containsExactlyInAnyOrder("a.b.OuterPlugin", "a.b.c.OuterComponent");
            assertThat(inner.classNames("a.b.c")).containsExactly("a.b.c.InnerPlugin");
        }
    }

    @Test
    void normalizesTheDirectoryRootAndDefiningLocation() throws Exception {
        Path root = Files.createDirectory(tempDir.resolve("exploded classes+#"));
        writeClass(root, "a.b.PluginMain");
        writeClass(root, "a.b.child.Component");
        writeClass(root, "a.bc.PrefixOnly");
        URL nonNormalizedLocation = root.resolve(".").toUri().toURL();
        assertThat(nonNormalizedLocation.getPath()).contains("/./");

        PluginCodeSource source = PluginCodeSource.resolve(generatedSubclass(Object.class, codeSource(nonNormalizedLocation)));
        try (URLClassLoader loader = loaderFor(root)) {
            Class<?> plugin = loader.loadClass("a.b.PluginMain");
            PluginCodeSource normalized = PluginCodeSource.resolve(plugin);

            assertThat(source.classNames("a.b")).containsExactlyInAnyOrder("a.b.PluginMain", "a.b.child.Component");
            assertThat(source.classNames("a.b")).containsExactlyInAnyOrderElementsOf(normalized.classNames("a.b"));
            assertThat(source.classNames("a.missing")).isEmpty();
            assertThat(source.classNames("/outside")).isEmpty();
            assertThat(source.defines(plugin)).isTrue();
        }
    }

    @Test
    void doesNotFollowSymlinkedPackageDirectories() throws Exception {
        Path root = Files.createDirectory(tempDir.resolve("classes"));
        Path outside = Files.createDirectory(tempDir.resolve("outside"));
        writeClass(root, "a.PluginMain");
        writeClass(outside, "c.ForeignComponent");
        Files.createSymbolicLink(root.resolve("a/linked"), outside);
        try (URLClassLoader loader = loaderFor(root)) {
            PluginCodeSource source = PluginCodeSource.resolve(loader.loadClass("a.PluginMain"));

            assertThat(Files.isRegularFile(root.resolve("a/linked/c/ForeignComponent.class"))).isTrue();
            assertThat(source.classNames("a")).containsExactly("a.PluginMain");
            assertThat(source.classNames("a.linked")).isEmpty();
            assertThat(source.classNames("a.linked.c")).isEmpty();
        }
    }

    @Test
    void aGeneratedSubclassWithoutCodeSourceResolvesToTheAuthorClass() throws Exception {
        assertResolvesToAuthorClass(null);
    }

    @Test
    void aGeneratedSubclassWithoutCodeSourceLocationResolvesToTheAuthorClass() throws Exception {
        assertResolvesToAuthorClass(codeSource(null));
    }

    @Test
    void aLocatedSubclassKeepsItsOwnSourceWhenItsParentIsAlsoLocated() throws Exception {
        Path parentJar = createJar("parent.jar", "a.b.Parent");
        Path childRoot = Files.createDirectory(tempDir.resolve("child-classes"));
        writeClass(childRoot, "a.b.OnlyInChildRoot");
        try (URLClassLoader loader = loaderFor(parentJar)) {
            Class<?> parent = loader.loadClass("a.b.Parent");
            Class<?> child = generatedSubclass(parent, codeSource(childRoot.toUri().toURL()));
            PluginCodeSource source = PluginCodeSource.resolve(child);

            assertThat(source.classNames("a.b")).containsExactly("a.b.OnlyInChildRoot");
            assertThat(source.defines(child)).isTrue();
            assertThat(source.defines(parent)).isFalse();
        }
    }

    @Test
    void returnsNoSourceWhenTheHierarchyHasNoLocationBeforePaper() {
        assertThat(JavaPlugin.class.getProtectionDomain().getCodeSource().getLocation()).isNotNull();
        assertThat(PluginCodeSource.resolve(generatedSubclass(JavaPlugin.class, codeSource(null)))).isNull();
        assertThat(PluginCodeSource.resolve(generatedSubclass(Object.class, null))).isNull();
    }

    @Test
    void remoteAndMissingLocationsAreNotLocalSources() throws Exception {
        Class<?> remote = generatedSubclass(Object.class, codeSource(URI.create("https://example.invalid/plugin.jar").toURL()));
        Class<?> missing = generatedSubclass(Object.class, codeSource(tempDir.resolve("missing.jar").toUri().toURL()));
        Class<?> local = generatedSubclass(Object.class, codeSource(tempDir.toUri().toURL()));

        assertThat(PluginCodeSource.resolve(remote)).isNull();
        assertThat(PluginCodeSource.resolve(missing)).isNull();
        assertThat(PluginCodeSource.resolve(local).defines(remote)).isFalse();
    }

    private void assertResolvesToAuthorClass(CodeSource generatedSource) throws Exception {
        Path jar = createJar("author.jar", "a.b.AuthorPlugin");
        try (URLClassLoader loader = loaderFor(jar)) {
            Class<?> author = loader.loadClass("a.b.AuthorPlugin");
            Class<?> generated = generatedSubclass(author, generatedSource);
            assertThat(generated.getProtectionDomain().getCodeSource()).isSameAs(generatedSource);
            PluginCodeSource source = PluginCodeSource.resolve(generated);

            assertThat(source.classNames("a.b")).containsExactly("a.b.AuthorPlugin");
            assertThat(source.defines(author)).isTrue();
            assertThat(source.defines(generated)).isFalse();
        }
    }

    private Path createJar(String fileName, String... classNames) throws IOException {
        Path jar = tempDir.resolve(fileName);
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar))) {
            for (String name : classNames) {
                output.putNextEntry(new JarEntry(classEntry(name)));
                output.write(classBytes(name));
                output.closeEntry();
            }
            for (String entry : new String[] {"a/b/package-info.class", "module-info.class",
                    "a/b/config.yml", "META-INF/versions/25/a/b/PluginMain.class"}) {
                output.putNextEntry(new JarEntry(entry));
                output.closeEntry();
            }
        }
        return jar;
    }

    private static void writeClass(Path root, String name) throws IOException {
        Path output = root.resolve(classEntry(name));
        Files.createDirectories(output.getParent());
        Files.write(output, classBytes(name));
    }

    private static byte[] classBytes(String name) {
        return new ByteBuddy().subclass(Object.class).name(name).make().getBytes();
    }

    private static String classEntry(String name) {
        return name.replace('.', '/') + ".class";
    }

    private static CodeSource codeSource(URL location) {
        return new CodeSource(location, (Certificate[]) null);
    }

    private static Class<?> generatedSubclass(Class<?> parent, CodeSource source) {
        return new ByteBuddy().subclass(parent).make()
                .load(parent.getClassLoader(), ClassLoadingStrategy.Default.WRAPPER.with(new ProtectionDomain(source, null)))
                .getLoaded();
    }

    private static URLClassLoader loaderFor(Path... locations) throws IOException {
        URL[] urls = new URL[locations.length];
        for (int index = 0; index < locations.length; index++) {
            urls[index] = locations[index].toUri().toURL();
        }
        return new URLClassLoader(urls, PluginCodeSourceTest.class.getClassLoader());
    }
}
