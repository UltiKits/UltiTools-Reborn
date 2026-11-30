package com.ultikits.ultitools.context;

import org.jetbrains.annotations.ApiStatus;

/** A rejected in-process test replacement; the ordinary server scan never validates replacements. */
@ApiStatus.Internal
public final class InvalidTestBeanReplacement extends IllegalArgumentException {
    /** Used only while validating replacements supplied by the test bootstrap. */
    InvalidTestBeanReplacement(String message) {
        super(message);
    }
}
