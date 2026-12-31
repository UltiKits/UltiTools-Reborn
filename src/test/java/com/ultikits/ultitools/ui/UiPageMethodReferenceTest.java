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
        return CompletableFuture.completedFuture(UiPage.next(state));
    }

    private CompletableFuture<Optional<Integer>> save(Integer state, Boolean yes, Executor executor) {
        throw new AssertionError();
    }

    @Test void boundOverloadedMethod() {
        var page = UiPage.of(1).view(n -> question).onAsync(this::save);
        assertEquals(Optional.of(1), page.on(1, true).toCompletableFuture().join());
    }

    private record State() {
        CompletableFuture<Optional<State>> on(Boolean yes) {
            return CompletableFuture.completedFuture(UiPage.next(this));
        }

        CompletableFuture<Optional<State>> on(Boolean yes, Executor executor) {
            throw new AssertionError();
        }
    }

    @Test void unboundOverloadedMethod() {
        var state = new State();
        var page = UiPage.of(state).view(n -> question).onAsync(State::on);
        assertEquals(Optional.of(state), page.on(state, true).toCompletableFuture().join());
    }
}
