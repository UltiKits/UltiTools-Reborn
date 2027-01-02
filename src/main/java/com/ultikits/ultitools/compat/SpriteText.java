package com.ultikits.ultitools.compat;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.util.UUID;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** Sprites and player heads inside text, which the server has from Adventure 4.25 (Paper 1.21.9). */
@ApiStatus.Internal
public final class SpriteText {

    private static final MethodHandle SPRITE = find("sprite", Key.class, Key.class);
    private static final MethodHandle HEAD = find("playerHead", UUID.class);

    private SpriteText() { }

    private static @Nullable MethodHandle find(String name, Class<?>... types) {
        try {
            Class<?> contents = Class.forName("net.kyori.adventure.text.object.ObjectContents");
            var lookup = MethodHandles.publicLookup();
            MethodHandle made = lookup.unreflect(contents.getMethod(name, types));
            MethodHandle shown = lookup.unreflect(Component.class.getMethod("object", contents));
            return MethodHandles.filterReturnValue(made,
                    shown.asType(shown.type().changeParameterType(0, made.type().returnType())));
        } catch (ReflectiveOperationException absent) {
            throw new ExceptionInInitializerError(absent);
        }
    }

    /** @return {@code null} where the server cannot send sprites */
    public static @Nullable Component sprite(Key atlas, Key sprite) {
        return SPRITE == null ? null : (Component) Platform.call(SPRITE, atlas, sprite);
    }

    /** @return {@code null} where the server cannot send heads */
    public static @Nullable Component head(UUID player) {
        return HEAD == null ? null : (Component) Platform.call(HEAD, player);
    }
}
