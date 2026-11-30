package com.ultikits.testfixtures;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.ultikits.ultitools.events.ModuleEvent;

/** Shared contracts and observations, outside either fixture module's scan package. */
public final class AssemblyFixtureSupport {
    public static final List<String> EVENTS = new ArrayList<>();

    private AssemblyFixtureSupport() {}

    @FunctionalInterface
    public interface TextProvider {
        String text();
    }

    @FunctionalInterface
    public interface Greeting extends TextProvider {}

    @FunctionalInterface
    public interface Phrase extends TextProvider {}

    public interface CacheProbe {
        Set<UUID> cachedPlayers();
    }

    public static class GreetingEvent extends ModuleEvent {}
}
