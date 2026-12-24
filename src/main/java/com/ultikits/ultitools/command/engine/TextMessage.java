package com.ultikits.ultitools.command.engine;

import com.mojang.brigadier.Message;
import com.ultikits.ultitools.text.Text;

/** A parser error kept as a catalogue text until its recipient, and so its language, is known. */
record TextMessage(Text text, String fallback) implements Message {
    @Override public String getString() { return fallback; }
}
