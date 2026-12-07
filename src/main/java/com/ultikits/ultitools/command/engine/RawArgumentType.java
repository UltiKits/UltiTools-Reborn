package com.ultikits.ultitools.command.engine;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.papermc.paper.command.brigadier.argument.CustomArgumentType;

enum RawArgumentType implements CustomArgumentType<String, String> {
    WORD(StringArgumentType.word()),
    TERMINAL(StringArgumentType.greedyString());

    private final StringArgumentType nativeType;

    RawArgumentType(StringArgumentType nativeType) {
        this.nativeType = nativeType;
    }

    @Override public String parse(StringReader reader) throws CommandSyntaxException {
        return TokenArgumentType.readUnquotedToken(reader);
    }

    @Override public ArgumentType<String> getNativeType() { return nativeType; }
}
