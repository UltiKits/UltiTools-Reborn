package com.ultikits.ultitools.ui;

import com.ultikits.ultitools.text.Text;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class UiPageMethodReferenceTest {
    private final Confirm question = Confirm.builder(Text.plain("Save?")).build();

    private CompletableFuture<Optional<Integer>> save(Integer state, Boolean yes) {
        return save(state, yes, Runnable::run);
    }

    private CompletableFuture<Optional<Integer>> save(Integer state, Boolean yes, Executor executor) {
        return CompletableFuture.supplyAsync(() -> yes ? UiPage.next(state) : UiPage.end(), executor);
    }

    @Test void boundOverloadedMethod() {
        var page = UiPage.of(1).view(n -> question).onAsync(this::save);
        assertEquals(Optional.of(1), page.on(1, true).toCompletableFuture().join());
        assertEquals(Optional.empty(), page.on(1, false).toCompletableFuture().join());
    }

    private record State() {
        CompletableFuture<Optional<State>> on(Boolean yes) {
            return on(yes, Runnable::run);
        }

        CompletableFuture<Optional<State>> on(Boolean yes, Executor executor) {
            return CompletableFuture.supplyAsync(() -> yes ? UiPage.next(this) : UiPage.end(), executor);
        }
    }

    @Test void unboundOverloadedMethod() {
        var state = new State();
        var page = UiPage.of(state).view(n -> question).onAsync(State::on);
        assertEquals(Optional.of(state), page.on(state, true).toCompletableFuture().join());
        assertEquals(Optional.empty(), page.on(state, false).toCompletableFuture().join());
    }
}
