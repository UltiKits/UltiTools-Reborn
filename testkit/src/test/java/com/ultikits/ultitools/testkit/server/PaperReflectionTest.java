package com.ultikits.ultitools.testkit.server;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaperReflectionTest {
    private static final ClassLoader LOADER = PaperReflectionTest.class.getClassLoader();
    private static final String SAMPLE = Sample.class.getName();

    @Test
    void namesEveryMissingMemberAndThePaperVersionAtOnce() {
        var paper = new PaperReflection(LOADER, "99.1-build");
        assertThat(paper.method(SAMPLE, "join", 1)).isNotNull();
        assertThat(paper.method(SAMPLE, "join", 2)).isNull();
        assertThat(paper.constructor(SAMPLE, "int", "double")).isNull();
        assertThat(paper.field(SAMPLE, "renamed")).isNull();
        assertThat(paper.field("net.minecraft.Removed", "INSTANCE")).isNull();

        assertThatThrownBy(paper::requireAll).isInstanceOf(IllegalStateException.class).hasMessage(
                "Test players do not support Paper 99.1-build yet. Missing server members: "
                        + SAMPLE + "#join with 2 parameter(s); " + SAMPLE + "(int, double); " + SAMPLE + ".renamed; "
                        + "net.minecraft.Removed");
    }

    @Test
    void usesTheFirstAlternativeThisServerHasAndOtherwiseNamesThemAll() {
        var paper = new PaperReflection(LOADER, "99.1-build");
        var found = paper.firstOf(() -> paper.field(SAMPLE, "renamed"), () -> paper.field(SAMPLE, "name"),
                () -> paper.field(SAMPLE, "neverTried"));
        paper.requireAll();
        assertThat(found.on(new Sample("first"))).isEqualTo("first");

        assertThat(paper.field(SAMPLE, "gone")).isNull();
        assertThat(paper.firstOf(() -> {
            paper.field(SAMPLE, "renamed");
            return paper.method(SAMPLE, "join", 2);
        }, () -> paper.field(SAMPLE, "gone"))).isNull();
        assertThatThrownBy(paper::requireAll).hasMessageEndingWith("Missing server members: " + SAMPLE + ".gone; "
                + SAMPLE + ".renamed and " + SAMPLE + "#join with 2 parameter(s) or " + SAMPLE + ".gone");
    }

    @Test
    void theServerMemberListReportsAnUnsupportedServerInsteadOfFailingLater() {
        // The unit test class path has the Paper API and MockBukkit, but no server.
        var paper = new PaperInternals(LOADER, "99.1-build");
        assertThatThrownBy(paper::requireAll).hasMessageContainingAll("Paper 99.1-build",
                "net.minecraft.network.Connection", "net.minecraft.server.MinecraftServer");
    }

    @Test
    void readsWritesAndInvokesNonPublicMembers() {
        var paper = new PaperReflection(LOADER, "99.1-build");
        var create = paper.constructor(SAMPLE, "String");
        var join = paper.method(SAMPLE, "join", 1);
        var name = paper.field(SAMPLE, "name");
        var fail = paper.method(SAMPLE, "fail", 0);
        paper.requireAll();

        Object sample = create.on(null, "first");
        assertThat(join.on(sample, List.of("a", "b"))).isEqualTo("first[a, b]");
        name.on(sample, "second");
        assertThat(name.on(sample)).isEqualTo("second");
        assertThatThrownBy(() -> fail.on(sample)).isInstanceOf(IllegalStateException.class)
                .hasMessage(SAMPLE + "#fail with 0 parameter(s) failed on Paper 99.1-build: "
                        + "java.lang.UnsupportedOperationException: fixture")
                .hasCauseInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> join.on(sample, 1)).hasMessageContaining("#join with 1 parameter(s) failed");
    }

    /** Test players must not affect server tests that never ask for one. */
    @Test
    void theProbeLoadsItsPlayerClassesOnlyOnDemand() throws Exception {
        var loaded = new ArrayList<String>();
        var isolated = new ClassLoader(LOADER) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("com.ultikits.ultitools.testkit.server.P")) {
                    synchronized (getClassLoadingLock(name)) {
                        Class<?> known = findLoadedClass(name);
                        return known == null ? define(name) : known;
                    }
                }
                return super.loadClass(name, resolve);
            }

            private Class<?> define(String name) throws ClassNotFoundException {
                loaded.add(name.substring(name.lastIndexOf('.') + 1));
                try (var input = LOADER.getResourceAsStream(name.replace('.', '/') + ".class")) {
                    byte[] code = input.readAllBytes();
                    return defineClass(name, code, 0, code.length);
                } catch (java.io.IOException failure) {
                    throw new ClassNotFoundException(name, failure);
                }
            }
        };
        // Initialization also verifies every method of the probe.
        // nosemgrep: java.lang.security.audit.unsafe-reflection.unsafe-reflection -- The class name is a constant.
        Class<?> probe = Class.forName(ProbePlugin.class.getName(), true, isolated);
        assertThat(probe.getClassLoader()).isSameAs(isolated);
        assertThat(loaded).contains("ProbePlugin").doesNotContain("ProbeClient", "PaperInternals", "PaperReflection");
    }

    static final class Sample {
        private String name;

        public Sample(String name) {
            this.name = name;
        }

        public String join(List<String> values) {
            return name + values;
        }

        public void fail() {
            throw new UnsupportedOperationException("fixture");
        }
    }
}
