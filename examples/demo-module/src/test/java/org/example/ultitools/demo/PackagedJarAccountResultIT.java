package org.example.ultitools.demo;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationElement;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.constantpool.FieldRefEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.JarFile;

import org.junit.jupiter.api.Test;

/**
 * Opens the demo's packaged JAR and checks that no class in it can answer a player-link completion
 * with {@code GameAccountResult.CREATED}: the demo ships no handler that claims to create game accounts.
 * <p>
 * The scan reads every field reference in each class's constant pool (how a class reaches an enum
 * constant in code) and every enum constant named in its annotations. Two positive controls, one per
 * path, prove the scan sees references the demo does make.
 */
@SuppressWarnings("PMD.ClassNamingConventions") // Maven Failsafe selects integration tests by the IT suffix.
class PackagedJarAccountResultIT {
    private static final String CREATED =
            "com/ultikits/ultitools/websocket/CloudPlayerLinks$GameAccountResult.CREATED";
    private static final String FIELD_CONTROL = "org/example/ultitools/demo/GreetingService.heartbeatCount";
    private static final String ENUM_CONTROL =
            "com/ultikits/ultitools/annotations/command/CmdTarget$CmdTargetType.PLAYER";

    @Test
    void scansClassRetentionAnnotationsOnMethodsParametersAndFields() throws IOException {
        Set<String> references = new TreeSet<>();
        try (var bytes = AnnotationFixture.class.getResourceAsStream("PackagedJarAccountResultIT$AnnotationFixture.class")) {
            collect(ClassFile.of().parse(bytes.readAllBytes()), references);
        }
        String owner = Site.class.getName().replace('.', '/');
        assertTrue(references.containsAll(Set.of(owner + ".METHOD", owner + ".PARAMETER", owner + ".FIELD")),
                () -> "missing CLASS-retention annotation references: " + references);
    }

    enum Site { METHOD, PARAMETER, FIELD }

    @Retention(RetentionPolicy.CLASS)
    @interface UsesSite {
        Site value();
    }

    static class AnnotationFixture {
        @UsesSite(Site.FIELD)
        String field;

        @UsesSite(Site.METHOD)
        void accept(@UsesSite(Site.PARAMETER) String value) {
            field = value;
        }
    }

    @Test
    void packagedJarReferencesNoCreatedAccountResult() throws IOException {
        Path jar = packagedJar();
        Set<String> references = references(jar);

        assertTrue(references.contains(FIELD_CONTROL),
                () -> "positive control: the scan must see the field reference " + FIELD_CONTROL + " in " + jar);
        assertTrue(references.contains(ENUM_CONTROL),
                () -> "positive control: the scan must see the enum constant " + ENUM_CONTROL + " in " + jar);
        assertFalse(references.contains(CREATED),
                () -> jar + " references " + CREATED
                        + "; the demo must not ship a handler that reports a created account");
    }

    /** @return the JAR Failsafe put on the class path for the demo's own classes, never target/classes */
    private static Path packagedJar() {
        Path location;
        try {
            location = Path.of(DemoModule.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        } catch (URISyntaxException ex) {
            throw new IllegalStateException("cannot read the demo's class location", ex);
        }
        assertTrue(Files.isRegularFile(location) && location.getFileName().toString().endsWith(".jar"),
                () -> "expected the packaged demo JAR on the class path, found " + location
                        + "; run this test with Failsafe after package");
        return location;
    }

    private static Set<String> references(Path jar) throws IOException {
        Set<String> references = new TreeSet<>();
        int classes = 0;
        try (JarFile file = new JarFile(jar.toFile())) {
            var entries = file.entries();
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                if (entry.isDirectory() || !entry.getName().endsWith(".class")) {
                    continue;
                }
                byte[] bytes;
                try (var in = file.getInputStream(entry)) {
                    bytes = in.readAllBytes();
                }
                collect(ClassFile.of().parse(bytes), references);
                classes++;
            }
        }
        assertTrue(classes > 0, () -> "no class found in " + jar);
        return references;
    }

    private static void collect(ClassModel model, Set<String> references) {
        for (PoolEntry entry : model.constantPool()) {
            if (entry instanceof FieldRefEntry field) {
                references.add(field.owner().asInternalName() + "." + field.name().stringValue());
            }
        }
        List<Annotation> annotations = new ArrayList<>();
        model.findAttribute(Attributes.runtimeVisibleAnnotations())
                .ifPresent(attribute -> annotations.addAll(attribute.annotations()));
        model.findAttribute(Attributes.runtimeInvisibleAnnotations())
                .ifPresent(attribute -> annotations.addAll(attribute.annotations()));
        model.methods().forEach(method -> {
            method.findAttribute(Attributes.runtimeVisibleAnnotations())
                    .ifPresent(attribute -> annotations.addAll(attribute.annotations()));
            method.findAttribute(Attributes.runtimeInvisibleAnnotations())
                    .ifPresent(attribute -> annotations.addAll(attribute.annotations()));
            method.findAttribute(Attributes.runtimeVisibleParameterAnnotations())
                    .ifPresent(attribute -> attribute.parameterAnnotations().forEach(annotations::addAll));
            method.findAttribute(Attributes.runtimeInvisibleParameterAnnotations())
                    .ifPresent(attribute -> attribute.parameterAnnotations().forEach(annotations::addAll));
        });
        model.fields().forEach(field -> {
            field.findAttribute(Attributes.runtimeVisibleAnnotations())
                    .ifPresent(attribute -> annotations.addAll(attribute.annotations()));
            field.findAttribute(Attributes.runtimeInvisibleAnnotations())
                    .ifPresent(attribute -> annotations.addAll(attribute.annotations()));
        });
        for (Annotation annotation : annotations) {
            collect(annotation, references);
        }
    }

    private static void collect(Annotation annotation, Set<String> references) {
        for (AnnotationElement element : annotation.elements()) {
            collect(element.value(), references);
        }
    }

    private static void collect(AnnotationValue value, Set<String> references) {
        if (value instanceof AnnotationValue.OfEnum constant) {
            String descriptor = constant.className().stringValue();
            String owner = descriptor.substring(1, descriptor.length() - 1);
            references.add(owner + "." + constant.constantName().stringValue());
        } else if (value instanceof AnnotationValue.OfAnnotation nested) {
            collect(nested.annotation(), references);
        } else if (value instanceof AnnotationValue.OfArray array) {
            array.values().forEach(item -> collect(item, references));
        }
    }
}
