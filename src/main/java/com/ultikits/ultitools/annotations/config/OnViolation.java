package com.ultikits.ultitools.annotations.config;

/**
 * What a load or reload does with a value in the configuration file that violates a constraint annotation.
 * <p>
 * Choose per setting. Continuing with a default is convenient for a volume or a refresh interval; for money,
 * permissions or anything else where a silently different value does harm, keep {@link #REFUSE}.
 *
 * @see Range#onViolation()
 * @see Size#onViolation()
 * @see Pattern#onViolation()
 * @since 7.10.0
 */
public enum OnViolation {
    /**
     * Refuses: at load the module does not load (a connected external plugin does not connect); a reload is refused and
     * the running values are kept. The default.
     */
    REFUSE,

    /**
     * Runs on the field's declared default in memory. One WARNING names the file, the key, the violation and the default,
     * and the reload report lists the same text, so {@code /ul reload} shows it to whoever ran it. The file is never
     * changed, and a later save does not write the default over the operator's value.
     * <p>
     * Only a value read from the file is replaced. An edit from the panel that violates the constraint is still refused,
     * and so is a reload that keeps an invalid value the code itself put into the field.
     * <p>
     * The declared default must exist and satisfy every constraint on the field; otherwise the configuration class is
     * refused at load as a declaration error, whatever the file holds. When a value also violates a constraint on the same
     * field that says {@link #REFUSE}, it is refused.
     */
    USE_DEFAULT
}
