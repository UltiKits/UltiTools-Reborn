package com.ultikits.ultitools.exceptions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ultikits.ultitools.abstracts.command.parser.TypeParseException;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.ConfigText;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import net.bytebuddy.ByteBuddy;
import net.bytebuddy.implementation.FixedValue;
import net.bytebuddy.matcher.ElementMatchers;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RefusalTest {
    @Test
    void carriesTheTextAndDescribesItForLogs() {
        Text translated = Text.of(MessageKey.of("homes", "limit_reached"), Arg.number("max", 3));

        assertThat(Refusal.of(translated).getText()).isSameAs(translated);
        assertThat(Refusal.of(translated)).hasMessage("homes:limit_reached");
        assertThat(Refusal.of(Text.literal(Component.text("Too many homes", NamedTextColor.RED))))
                .hasMessage("Too many homes");
        assertThat(Refusal.of(ConfigText.of("&cHi {name}").with(Arg.string("name", "x")))).hasMessage("&cHi {name}");
    }

    @Test
    void hasAStackTraceAndNeverACause() {
        var refusal = Refusal.of(Text.plain("no"));

        assertThat(refusal.getStackTrace()).isNotEmpty();
        assertThat(refusal).hasNoCause();
        assertThatThrownBy(() -> refusal.initCause(new IOException())).isInstanceOf(IllegalStateException.class);
        assertThat(refusal).hasNoCause();
    }

    @Test
    void refusesANullText() {
        assertThatThrownBy(() -> Refusal.of(null)).isInstanceOf(NullPointerException.class);
    }

    /** {@link Text} may gain kinds in a minor release; an exception that carries one must still be created. */
    @ParameterizedTest
    @CsvSource({"com.ultikits.ultitools.exceptions.Refusal, of",
        "com.ultikits.ultitools.abstracts.command.parser.TypeParseException, localized"})
    void aKindOfTextAddedLaterIsDescribedByItsOwnString(String type, String factory) throws Exception {
        var future = new FutureTextLoader();
        Object text = future.newKind().getConstructor().newInstance();

        var thrown = (Throwable) future.loadClass(type)
                .getMethod(factory, future.loadClass(Text.class.getName())).invoke(null, text);

        assertThat(thrown).hasMessage("a later kind");
        assertThat(thrown.getClass().getMethod("getText").invoke(thrown)).isSameAs(text);
        assertThat(thrown.getClass()).as("control: the framework's class, loaded beside a changed Text")
                .isNotIn(Refusal.class, TypeParseException.class);
    }

    /** The framework's classes beside a {@link Text} that permits one more kind. */
    private static final class FutureTextLoader extends ClassLoader {
        private static final String NEW_KIND = Text.class.getName() + "NewKind";
        private final Map<String, byte[]> changed = new HashMap<>();

        FutureTextLoader() {
            super(RefusalTest.class.getClassLoader());
            changed.put(Text.class.getName(), new ByteBuddy().redefine(Text.class).unsealed().make().getBytes());
            changed.put(NEW_KIND, new ByteBuddy().subclass(Object.class).implement(Text.class).name(NEW_KIND)
                    .method(ElementMatchers.isToString()).intercept(FixedValue.value("a later kind")).make().getBytes());
        }

        Class<?> newKind() throws ClassNotFoundException { return loadClass(NEW_KIND); }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.startsWith("com.ultikits.")) return super.loadClass(name, resolve);
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                return loaded == null ? define(name) : loaded;
            }
        }

        private Class<?> define(String name) throws ClassNotFoundException {
            byte[] bytes = changed.get(name);
            try (var input = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                if (bytes == null) {
                    if (input == null) throw new ClassNotFoundException(name);
                    bytes = input.readAllBytes();
                }
            } catch (IOException failure) {
                throw new ClassNotFoundException(name, failure);
            }
            return defineClass(name, bytes, 0, bytes.length);
        }
    }
}
