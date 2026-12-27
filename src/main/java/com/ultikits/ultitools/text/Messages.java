package com.ultikits.ultitools.text;

import java.util.Locale;
import java.util.Objects;
import java.util.function.BiConsumer;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.jetbrains.annotations.ApiStatus;

/**
 * Thread-safe message rendering, callable from any thread. Modules and external plugins with
 * bundled catalogues receive a view bound to their own namespace. External plugins without a
 * bundled catalogue inherit the framework instance without a namespace guarantee. All views can
 * render explicit keys from any published namespace.
 *
 * <p>Lookup order: requested exactly, requested language; fallback() exactly, fallback() language;
 * source language exactly, source language's language; then the key itself. Each candidate is tried
 * exactly and then by language only; a candidate equal to an earlier one is skipped.
 * An absent catalogue or key never throws and logs one WARNING per (key, requested locale) pair.
 * For argument formatting syntax: see {@link Arg}.
 */
@ApiStatus.NonExtendable
public interface Messages {
    /** Returns this instance's module namespace, or {@code ultitools} for the framework. */
    String namespace();

    /** Returns {@code MessageKey.of(namespace(), path)}. */
    MessageKey key(String path);

    /** Renders in the requested locale; never throws for a missing key or translation. */
    Component render(Text text, Locale locale);

    /** Renders using the viewer's {@link LocaleResolver#resolve(Audience) resolved locale}. */
    Component render(Text text, Audience viewer);

    /** Shorthand for {@code render(Text.of(key, args), locale)}. */
    default Component render(MessageKey key, Locale locale, Arg... args) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(locale, "locale");
        Objects.requireNonNull(args, "args");
        return render(Text.of(key, args), locale);
    }

    /** Shorthand for {@code render(Text.of(key, args), viewer)}. */
    default Component render(MessageKey key, Audience viewer, Arg... args) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(viewer, "viewer");
        Objects.requireNonNull(args, "args");
        return render(Text.of(key, args), viewer);
    }

    /**
     * Returns {@code Text.of(key(path), args)}; {@code path} is relative to this view's
     * namespace, and an invalid path fails the same way {@link #key(String)} does.
     * <p>
     * A view without a namespace of its own -- an external plugin that bundles no catalogue --
     * currently resolves {@code path} under {@value MessageKey#FRAMEWORK_NAMESPACE}, the framework
     * namespace, which {@link #namespace()} also currently returns. This namespace is not guaranteed.
     * <p>
     * Use this to build deferred text for {@link #send(Audience, Text)},
     * {@link #sendActionBar(Audience, Text)}, {@link #shared(Text)} or an
     * {@code ItemSpec} without repeatedly writing {@code key(path)}.
     * @since 7.3.0
     */
    default Text text(String path, Arg... args) {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(args, "args");
        return Text.of(key(path), args);
    }

    /**
     * Renders text for a log line: in the server's fallback language ({@link LocaleResolver#fallback()}),
     * the language console output uses, and without colours, decorations, click or hover events.
     * Line breaks are kept. A missing key gives the key itself, as {@link #render(Text, Locale)} does.
     * <p>
     * Combine it with {@link #text(String, Arg...)} for a key in this view's namespace:
     * {@code getLogger().info(messages.plain(messages.text("shop.loaded", Arg.number("count", count))))}.
     * @since 7.10.0
     */
    default String plain(Text text) {
        Objects.requireNonNull(text, "text");
        // Every non-player audience resolves to the fallback language, see LocaleResolver.
        return PlainTextComponentSerializer.plainText().serialize(render(text, Audience.empty()));
    }

    /**
     * Expands a forwarding audience with {@link Audience#forEachAudience(java.util.function.Consumer)}
     * and invokes the action once per leaf recipient with text rendered in that recipient's locale.
     * Within one call, recipients with the same resolved locale share the rendered component.
     * Never invokes the action for the forwarding audience itself.
     * Expanding the server audience is safe from any thread: Paper iterates a copy-on-write snapshot
     * of the online players, so a player who joins during the call may be skipped and one who quits
     * during the call may still be passed to the action, where sending is a no-op.
     */
    void forEachRecipient(Audience audience, Text text, BiConsumer<? super Audience, ? super Component> action);

    /** Sends chat text in each recipient's resolved locale. */
    default void send(Audience audience, Text text) {
        Objects.requireNonNull(audience, "audience");
        Objects.requireNonNull(text, "text");
        forEachRecipient(audience, text, Audience::sendMessage);
    }

    /** Shorthand for {@code send(audience, Text.of(key, args))}. */
    default void send(Audience audience, MessageKey key, Arg... args) {
        Objects.requireNonNull(audience, "audience");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(args, "args");
        send(audience, Text.of(key, args));
    }

    /**
     * Sends chat text for a namespace-relative path.
     * Shorthand for {@code send(audience, text(path, args))}; see {@link #text(String, Arg...)}
     * for namespace resolution.
     * <p>
     * This is deliberately not an overload of {@link #send(Audience, Text)} or
     * {@link #send(Audience, MessageKey, Arg...)}: an overload taking {@code String} would make
     * an existing call whose text argument is a {@code null} literal ambiguous.
     * @since 7.3.0
     */
    default void sendPath(Audience audience, String path, Arg... args) {
        send(audience, text(path, args));
    }

    /** Sends action-bar text in each recipient's resolved locale. */
    default void sendActionBar(Audience audience, Text text) {
        Objects.requireNonNull(audience, "audience");
        Objects.requireNonNull(text, "text");
        forEachRecipient(audience, text, Audience::sendActionBar);
    }

    /**
     * Shorthand for {@code sendActionBar(audience, Text.of(key, args))}.
     * @since 7.3.0
     */
    default void sendActionBar(Audience audience, MessageKey key, Arg... args) {
        Objects.requireNonNull(audience, "audience");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(args, "args");
        sendActionBar(audience, Text.of(key, args));
    }

    /**
     * Sends action-bar text for a namespace-relative path.
     * Shorthand for {@code sendActionBar(audience, text(path, args))}.
     * @since 7.3.0
     */
    default void sendActionBarPath(Audience audience, String path, Arg... args) {
        sendActionBar(audience, text(path, args));
    }

    /**
     * Returns text for a shared object (entity name, text display or shared boss bar).
     * In auto mode a translated text becomes a translatable component for Paper's per-client
     * rendering; in forced mode it is rendered server-side in the forced locale. Per-player
     * overrides cannot apply to shared objects. Literal text remains literal.
     * In auto mode the translatable component's fallback is the plain text rendered under
     * {@link LocaleResolver#fallback()}, with arguments formatted in that fallback locale.
     * <p>
     * A {@link ConfigText} is rendered once, in the forced locale or else in {@link LocaleResolver#fallback()}: numbers,
     * lengths of time and nested messages in it do not follow each client. To have them follow it, pass the text as an
     * argument of a message of the language files.
     */
    Component shared(Text text);

    /** Returns whether the exact locale or its language defines the key, without fallback. */
    boolean isDefined(MessageKey key, Locale locale);
}
