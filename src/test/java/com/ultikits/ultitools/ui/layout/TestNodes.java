package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.ui.FormInput;

/** Builds internal leaves for renderer and fallback tests in other packages. */
public final class TestNodes {
    private TestNodes() {}

    public static <A> Node<A> sprite(String id, int width, int height, int tint) {
        return new Node.Sprite<>(id, width, height, tint);
    }

    public static <A> Node<A> nativeControl(FormInput<?> input, int width, int height) {
        return new Node.NativeControl<>(input, width, height);
    }
}
