package com.ultikits.ultitools.compat;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("class files are read without loading the class")
class ClassBytesTest {

    @Retention(RetentionPolicy.RUNTIME)
    @interface Needs {
        String[] value();

        String note() default "";
    }

    @Retention(RetentionPolicy.CLASS)
    @interface Invisible {
        String[] value();
    }

    @Target({ElementType.FIELD, ElementType.TYPE_USE})
    @interface Marked { }

    @Needs(value = {"one", "two"}, note = "not in an array")
    @Invisible("three")
    private static class Member extends Thread {
        /** Takes two places in the constant pool. */
        static final long WIDE = 1234567890123L;
        static final String TEXT = "text after it";
        @Marked String declared;
        List<@Marked String> argument;
        @Marked String[] elements;
        String @Marked [] array;
        Member.@Marked Inner inner;
        String plain;

        class Inner { }
    }

    @Test
    void constants() throws IOException {
        byte[] member = bytes(Member.class);
        assertThat(ClassBytes.mentions(member, "text after it")).isTrue();
        assertThat(ClassBytes.mentions(member, "text after i")).isFalse();
        assertThat(ClassBytes.mentions(member, Needs.class.descriptorString())).isTrue();
        assertThat(ClassBytes.mentions(bytes(ClassBytesTest.class), "absent".repeat(2))).isFalse();
    }

    @Test
    void parents() throws IOException {
        class Local { }
        Object anonymous = new Object() { };
        String self = "com/ultikits/ultitools/compat/ClassBytesTest";
        assertThat(ClassBytes.declaration(bytes(Member.class)).parents()).containsExactlyInAnyOrder("java/lang/Thread", self);
        assertThat(ClassBytes.declaration(bytes(Local.class)).parents()).containsExactlyInAnyOrder("java/lang/Object", self);
        assertThat(ClassBytes.declaration(bytes(anonymous.getClass())).parents())
                .containsExactlyInAnyOrder("java/lang/Object", self);
        assertThat(ClassBytes.declaration(bytes(ClassBytesTest.class)).parents()).containsExactly("java/lang/Object");
        assertThat(ClassBytes.declaration(bytes(Object.class)).parents()).isEmpty();
    }

    @Test
    void textsOfAnAnnotation() throws IOException {
        var declaration = ClassBytes.declaration(bytes(Member.class));
        assertThat(declaration.texts(Needs.class.descriptorString())).containsExactly("one", "two");
        assertThat(declaration.texts(Invisible.class.descriptorString())).isEmpty();
        assertThat(declaration.texts("Lno/Such;")).isEmpty();
    }

    @Test
    void annotatedFields() throws IOException {
        assertThat(ClassBytes.annotatedFields(bytes(Member.class), Marked.class.descriptorString()::equals))
                .containsExactlyInAnyOrder("declared", "elements", "array", "inner");
        assertThat(ClassBytes.annotatedFields(bytes(Member.class), "Lno/Such;"::equals)).isEmpty();
    }

    private static byte[] bytes(Class<?> type) throws IOException {
        try (var in = type.getResourceAsStream(type.getName().substring(type.getName().lastIndexOf('.') + 1) + ".class")) {
            return in.readAllBytes();
        }
    }
}
