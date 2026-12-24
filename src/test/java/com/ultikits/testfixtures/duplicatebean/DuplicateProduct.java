package com.ultikits.testfixtures.duplicatebean;

import com.ultikits.ultitools.annotations.PostConstruct;
import com.ultikits.ultitools.annotations.PreDestroy;
import java.util.List;

/** Records which of two same-named factory products the container assembled and destroyed. */
public class DuplicateProduct {
    private final List<String> events;
    private final Runnable onAssembly;

    public DuplicateProduct(List<String> events, Runnable onAssembly) {
        this.events = events;
        this.onAssembly = onAssembly;
        events.add("created");
    }

    @PostConstruct
    void start() {
        events.add("started");
        onAssembly.run();
    }

    @PreDestroy
    void stop() {
        events.add("stopped");
    }
}
