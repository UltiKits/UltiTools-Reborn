package com.ultikits.ultitools.stub;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;

/** Keeps the click callbacks of chat texts as Paper does, which MockBukkit does not, so that a test can click them. */
public final class ClickCallbacks implements ClickCallback.Provider {
    private record Stored(ClickCallback<Audience> action, ClickCallback.Options options) { }

    private static final Map<ClickEvent<?>, Stored> CALLBACKS = new ConcurrentHashMap<>();

    @Override public ClickEvent<?> create(ClickCallback<Audience> callback, ClickCallback.Options options) {
        var event = ClickEvent.suggestCommand("callback " + CALLBACKS.size());
        CALLBACKS.put(event, new Stored(callback, options));
        return event;
    }

    /** Clicks a chat text that has a callback. */
    public static void click(Component text, Audience viewer) { stored(text).action().accept(viewer); }

    public static ClickCallback.Options options(Component text) { return stored(text).options(); }

    private static Stored stored(Component text) {
        var event = text.clickEvent();
        if (event == null || !CALLBACKS.containsKey(event)) {
            throw new AssertionError("No callback on " + text);
        }
        return CALLBACKS.get(event);
    }
}
