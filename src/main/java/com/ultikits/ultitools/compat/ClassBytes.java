package com.ultikits.ultitools.compat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.bytebuddy.jar.asm.AnnotationVisitor;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.FieldVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import net.bytebuddy.jar.asm.TypePath;
import net.bytebuddy.utility.OpenedClassReader;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** Reads class files without loading the class. {@code java.lang.classfile} does this from Java 24. */
@ApiStatus.Internal
public final class ClassBytes {

    private static final int API = OpenedClassReader.ASM_API;
    private static final int SKIP = ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES;
    private static final int UTF8 = 1;
    private static final int CLASS = 7;
    private static final int FIELD = 9;
    private static final int INTERFACE_METHOD = 11;

    private ClassBytes() { }

    /** Whether the constant pool holds this ASCII text. */
    public static boolean mentions(byte[] bytes, String text) {
        ClassReader reader = OpenedClassReader.of(bytes);
        for (int i = 1; i < reader.getItemCount(); i++) {
            // Points behind the tag, or is 0 for the second slot of a long or double.
            int at = reader.getItem(i);
            if (at > 0 && bytes[at - 1] == UTF8 && holds(bytes, at, reader.readUnsignedShort(at), text)) {
                return true;
            }
        }
        return false;
    }

    private static boolean holds(byte[] bytes, int at, int length, String text) {
        if (length != text.length()) {
            return false;
        }
        for (int i = 0; i < length; i++) {
            if (bytes[at + 2 + i] != text.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    public static Declaration declaration(byte[] bytes) {
        var declaration = new Declaration();
        OpenedClassReader.of(bytes).accept(declaration, SKIP);
        return declaration;
    }

    /** What a class file says about its class. Class names have the form {@code java/lang/String}. */
    public static final class Declaration extends ClassVisitor {
        private String name;
        private final Set<String> parents = new LinkedHashSet<>();
        private final Map<String, List<String>> texts = new HashMap<>();

        private Declaration() {
            super(API);
        }

        /** The superclass and the class this one is declared in. */
        public Set<String> parents() {
            return parents;
        }

        /** The text in the array elements of a run-time visible annotation. */
        public List<String> texts(String annotation) {
            return texts.getOrDefault(annotation, List.of());
        }

        @Override
        public void visit(int version, int access, String self, String signature, String superclass, String[] interfaces) {
            name = self;
            if (superclass != null) {
                parents.add(superclass);
            }
        }

        /** Local and anonymous classes. */
        @Override
        public void visitOuterClass(String owner, String method, String descriptor) {
            parents.add(owner);
        }

        /** Member classes. */
        @Override
        public void visitInnerClass(String inner, String outer, String simpleName, int access) {
            if (inner.equals(name) && outer != null) {
                parents.add(outer);
            }
        }

        @Override
        public @Nullable AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            if (!visible) {
                return null;
            }
            List<String> found = texts.computeIfAbsent(descriptor, key -> new ArrayList<>());
            return new AnnotationVisitor(API) {
                @Override
                public AnnotationVisitor visitArray(String element) {
                    return new AnnotationVisitor(API) {
                        @Override
                        public void visit(String index, Object value) {
                            if (value instanceof String text) {
                                found.add(text);
                            }
                        }
                    };
                }
            };
        }
    }

    /**
     * A class that a class file refers to, or a member of one. Array types count as their element type.
     *
     * @param member     the name of the field or method, or {@code null} for the class itself
     * @param descriptor its descriptor, or {@code null}
     */
    public record Use(String owner, @Nullable String member, @Nullable String descriptor) {
        public boolean isConstructor() {
            return "<init>".equals(member);
        }
    }

    /**
     * The classes, fields and methods in the constant pool, and so also those of method references.
     *
     * @param wanted which classes matter
     */
    public static Set<Use> uses(byte[] bytes, Predicate<String> wanted) {
        ClassReader reader = OpenedClassReader.of(bytes);
        char[] buffer = new char[reader.getMaxStringLength()];
        var uses = new LinkedHashSet<Use>();
        for (int i = 1; i < reader.getItemCount(); i++) {
            int at = reader.getItem(i);
            int tag = at == 0 ? 0 : bytes[at - 1];
            if (tag == CLASS) {
                String element = elementType(reader.readUTF8(at, buffer));
                if (element != null && wanted.test(element)) {
                    uses.add(new Use(element, null, null));
                }
            } else if (tag >= FIELD && tag <= INTERFACE_METHOD) {
                String owner = reader.readClass(at, buffer);
                int member = reader.getItem(reader.readUnsignedShort(at + 2));
                if (wanted.test(owner)) {
                    uses.add(new Use(owner, reader.readUTF8(member, buffer), reader.readUTF8(member + 2, buffer)));
                }
            }
        }
        return uses;
    }

    private static @Nullable String elementType(String name) {
        if (name.charAt(0) != '[') {
            return name;
        }
        return name.endsWith(";") ? name.substring(name.indexOf('L') + 1, name.length() - 1) : null;
    }

    /**
     * What a class file declares.
     *
     * @param parents the superclass and the interfaces
     * @param members the fields and methods
     */
    public record Shape(List<String> parents, Set<Member> members) { }

    /** A field or method by its name and descriptor. */
    public record Member(String name, String descriptor) { }

    public static Shape shape(byte[] bytes) {
        ClassReader reader = OpenedClassReader.of(bytes);
        var members = new HashSet<Member>();
        reader.accept(new ClassVisitor(API) {
            @Override
            public @Nullable FieldVisitor visitField(int access, String field, String type, String signature, Object value) {
                members.add(new Member(field, type));
                return null;
            }

            @Override
            public @Nullable MethodVisitor visitMethod(int access, String method, String type, String signature,
                    String[] exceptions) {
                members.add(new Member(method, type));
                return null;
            }
        }, SKIP);
        var parents = new ArrayList<String>();
        if (reader.getSuperName() != null) {
            parents.add(reader.getSuperName());
        }
        parents.addAll(List.of(reader.getInterfaces()));
        return new Shape(parents, members);
    }

    /**
     * The fields with an annotation whose descriptor matches, visible at run time or not: on the field or on its type
     * itself, not on an array element or a type argument.
     */
    public static Set<String> annotatedFields(byte[] bytes, Predicate<String> wanted) {
        var names = new HashSet<String>();
        OpenedClassReader.of(bytes).accept(new ClassVisitor(API) {
            @Override
            public FieldVisitor visitField(int access, String field, String type, String signature, Object value) {
                return new FieldVisitor(API) {
                    @Override
                    public @Nullable AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                        return add(descriptor);
                    }

                    @Override
                    public @Nullable AnnotationVisitor visitTypeAnnotation(int reference, TypePath path,
                            String descriptor, boolean visible) {
                        return onTypeItself(path) ? add(descriptor) : null;
                    }

                    private @Nullable AnnotationVisitor add(String descriptor) {
                        if (wanted.test(descriptor)) {
                            names.add(field);
                        }
                        return null;
                    }
                };
            }
        }, SKIP);
        return names;
    }

    private static boolean onTypeItself(@Nullable TypePath path) {
        for (int i = 0; path != null && i < path.getLength(); i++) {
            if (path.getStep(i) != TypePath.INNER_TYPE) {
                return false;
            }
        }
        return true;
    }
}
