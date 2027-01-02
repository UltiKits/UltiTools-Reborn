package com.ultikits.ultitools.compat;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import net.kyori.adventure.key.Key;
import org.junit.jupiter.api.condition.EnabledIf;

/** For tests of pages with sprites or heads in their text, which servers before 1.21.9 cannot send. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@EnabledIf(value = "com.ultikits.ultitools.compat.NeedsSprites$Server#sends", disabledReason = "No sprites before 1.21.9")
public @interface NeedsSprites {

    /** Asks the server under test. */
    final class Server {
        private Server() { }

        public static boolean sends() {
            return SpriteText.sprite(Key.key("minecraft:items"), Key.key("minecraft:item/stone")) != null;
        }
    }
}
