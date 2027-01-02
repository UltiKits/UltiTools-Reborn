package com.ultikits.ultitools.stub;

import net.kyori.adventure.text.Component;

/** Recognizes sprites and heads inside text. Their type came with Paper 1.21.9, so tests cannot name it in code. */
public final class ObjectTexts {
    private static final Class<?> TYPE = type();

    private ObjectTexts() { }

    public static boolean isObject(Component text) { return TYPE != null && TYPE.isInstance(text); }

    private static Class<?> type() {
        try {
            return Class.forName("net.kyori.adventure.text.ObjectComponent");
        } catch (ClassNotFoundException olderPaper) {
            return null;
        }
    }
}
