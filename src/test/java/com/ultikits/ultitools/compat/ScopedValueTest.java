package com.ultikits.ultitools.compat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.NoSuchElementException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("a scoped value is bound while one operation runs, on its thread only")
class ScopedValueTest {

    private final ScopedValue<String> value = ScopedValue.newInstance();

    @Test
    void unboundOutside() {
        assertThat(value.isBound()).isFalse();
        assertThat(value.orElse("other")).isEqualTo("other");
        assertThatThrownBy(value::get).isInstanceOf(NoSuchElementException.class);
        assertThat(ScopedValue.where(value, "bound").<String, RuntimeException>call(value::get)).isEqualTo("bound");
        assertThat(value.isBound()).isFalse();
    }

    @Test
    void innerBindingHidesTheOuterOne() {
        ScopedValue.where(value, "outer").run(() -> {
            ScopedValue.where(value, "inner").run(() -> assertThat(value.get()).isEqualTo("inner"));
            assertThat(value.get()).isEqualTo("outer");
        });
        assertThat(value.isBound()).isFalse();
    }

    @Test
    void anExceptionEndsTheBinding() {
        ScopedValue.where(value, "outer").run(() -> {
            assertThatThrownBy(() -> ScopedValue.where(value, "inner").call(() -> {
                throw new IOException("checked");
            })).isInstanceOf(IOException.class).hasMessage("checked");
            assertThat(value.get()).isEqualTo("outer");
        });
        assertThatThrownBy(() -> ScopedValue.where(value, "failing").run(() -> {
            throw new StackOverflowError();
        })).isInstanceOf(StackOverflowError.class);
        assertThat(value.isBound()).isFalse();
    }

    @Test
    void nullIsAValue() {
        ScopedValue.where(value, null).run(() -> {
            assertThat(value.isBound()).isTrue();
            assertThat(value.get()).isNull();
            assertThat(value.orElse("other")).isNull();
        });
        assertThat(value.isBound()).isFalse();
    }

    @Test
    void valuesAreIndependent() {
        ScopedValue<String> second = ScopedValue.newInstance();
        List<Object> seen = new ArrayList<>();
        ScopedValue.where(value, "first").run(() -> {
            seen.add(second.isBound());
            ScopedValue.where(second, "second").run(() -> seen.add(value.get()));
        });
        assertThat(seen).containsExactly(false, "first");
    }

    @Test
    void otherThreadsDoNotSeeIt() {
        var platform = new CompletableFuture<Boolean>();
        var virtual = new CompletableFuture<Boolean>();
        ScopedValue.where(value, "here").run(() -> {
            Thread.ofPlatform().start(() -> platform.complete(value.isBound()));
            Thread.ofVirtual().start(() -> virtual.complete(value.isBound()));
            CompletableFuture.allOf(platform, virtual).orTimeout(10, TimeUnit.SECONDS).join();
        });
        assertThat(platform.join()).isFalse();
        assertThat(virtual.join()).isFalse();
    }
}
