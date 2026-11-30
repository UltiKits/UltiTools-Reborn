package com.ultikits.ultitools.command.engine;

import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.io.Serial;

/** An annotation model that cannot describe one unambiguous command tree. */
public final class CommandCompilationException extends IllegalArgumentException {
    @Serial
    private static final long serialVersionUID = 3018249720476480528L;

    private final transient Diagnostic diagnostic;

    /** @param message the executor, method, format and reason */
    public CommandCompilationException(String message) {
        super(message);
        diagnostic = null;
    }

    CommandCompilationException(ErrorCode code, String reason) {
        this(new Diagnostic(code, reason));
    }

    private CommandCompilationException(Diagnostic diagnostic) {
        super(diagnostic.render());
        this.diagnostic = diagnostic;
    }

    /** @return the structured failure, or null for a legacy message-only exception */
    @ApiStatus.Internal
    public @Nullable Diagnostic diagnostic() {
        return diagnostic;
    }
}
