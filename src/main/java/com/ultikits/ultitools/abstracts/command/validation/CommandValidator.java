package com.ultikits.ultitools.abstracts.command.validation;

import com.ultikits.ultitools.abstracts.command.CommandContext;
import com.ultikits.ultitools.text.Text;

import javax.annotation.Nullable;
import java.util.Objects;

/**
 * Interface for command validation following the Chain of Responsibility pattern.
 * Validators are executed in order and can stop the chain by returning a failed result.
 *
 * @author wisdomme
 * @version 2.0.0
 * @since 6.2.0
 */
public interface CommandValidator {

    /**
     * Validates the command context.
     *
     * @param context the command context to validate
     * @return the validation result
     */
    ValidationResult validate(CommandContext context);

    /**
     * Gets the order of this validator. Lower values are executed first.
     *
     * @return the order value
     */
    default int getOrder() {
        return 0;
    }

    /**
     * Checks if this validator should be applied to the given context.
     * <p>
     * An exception thrown here refuses the dispatch like one thrown from
     * {@link #validate(CommandContext)}: the validators that already passed receive
     * {@link #onRefused(CommandContext)}, and the exception propagates unchanged (as of 6.3.0).
     *
     * @param context the command context
     * @return true if this validator should be applied
     */
    default boolean shouldValidate(CommandContext context) {
        return true;
    }

    /**
     * Gets the name of this validator for debugging and logging purposes.
     *
     * @return the validator name
     */
    default String getName() {
        return this.getClass().getSimpleName();
    }

    /**
     * Invoked once, after the mapped command method has returned or thrown, for each validator
     * whose {@link #validate(CommandContext)} succeeded during the chain run that gated this
     * invocation. Never invoked for a validator that did not run -- skipped via
     * {@link #shouldValidate(CommandContext)}, or never reached because an earlier validator in
     * the chain failed. Validators are invoked in the same order the chain validated them, i.e.
     * ascending {@link #getOrder()}. A method that refuses invokes {@link #onRefused(CommandContext)} instead, so
     * a validator that takes something in {@code validate} must override both hooks to give it back.
     * <p>
     * "In the chain that ran" and "receives this call" are the same fact by construction: the
     * caller drives this hook from {@code ValidatorChain.ChainValidationResult#getPassedValidators()},
     * never from a hard-coded reference to a specific validator instance.
     * <p>
     * The default implementation is a no-op, so existing validators that only gate -- and have no
     * side effect to apply afterward -- require no change.
     *
     * @param context          the command context
     * @param commandSucceeded {@code true} if the mapped method returned without throwing,
     *                         {@code false} if it threw
     * @since 6.3.0
     */
    // The empty body IS the design: it is what keeps this default method source- and
    // binary-compatible with every pre-6.3.0 CommandValidator implementation, per the javadoc
    // above ("existing validators that only gate ... require no change").
    @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
    default void onComplete(CommandContext context, boolean commandSucceeded) {
    }

    /**
     * Invoked once, instead of {@link #onComplete(CommandContext, boolean)}, for each validator
     * whose {@link #validate(CommandContext)} succeeded when the dispatch is then refused before
     * the mapped method runs: by a validator later in the chain, by an exception from a later
     * validator's {@link #shouldValidate(CommandContext)} or {@link #validate(CommandContext)}, by
     * the argument-count check, or because a parameter could not be parsed. Validators are invoked
     * in chain order. Never invoked for a validator that did not run or that refused.
     * <p>
     * As of 7.10.1 it is also invoked, instead of {@code onComplete}, when the mapped method was queued
     * but is cancelled before it starts. It then runs on the thread that cancels the queued work.
     * Before, neither hook was invoked.
     * <p>
     * As of 7.12.1 it is also invoked when an executor's override of {@code executeCommand} throws
     * before it calls {@code super.executeCommand}. Before, neither hook was invoked. If such an override
     * has left that call to another thread or a later task, the mapped method still runs when the call is
     * made, and {@code onComplete} then follows this hook.
     * <p>
     * As of 7.13.0 it is also invoked, instead of {@code onComplete}, after the mapped method has run and said
     * no with a {@link com.ultikits.ultitools.exceptions.Refusal}, on the thread that ran the method.
     * <p>
     * A validator that acquires something in {@code validate} -- {@code UsageLockValidator} takes
     * its lock there -- releases it here. The mapped method never ran, or ran and refused, so effects that
     * belong to an invocation (a cooldown) are not applied. Before 6.3.0 these refusals released nothing, and a
     * {@code @UsageLimit} lock stayed held until the player quit (#568).
     * <p>
     * The default implementation is a no-op, like {@code onComplete}'s.
     *
     * @param context the command context
     * @since 6.3.0
     */
    // The empty body IS the design, for the same compatibility reason as onComplete's above.
    @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
    default void onRefused(CommandContext context) {
    }

    /**
     * Result of a validation operation.
     */
    final class ValidationResult {
        private final boolean valid;
        private final String errorMessage;
        private final String errorKey;
        private final Text errorText;

        private ValidationResult(boolean valid, @Nullable String errorMessage, @Nullable String errorKey) {
            this(valid, errorMessage, errorKey, null);
        }

        private ValidationResult(boolean valid, @Nullable String errorMessage, @Nullable String errorKey,
                                 @Nullable Text errorText) {
            this.valid = valid;
            this.errorMessage = errorMessage;
            this.errorKey = errorKey;
            this.errorText = errorText;
        }

        /**
         * Creates a failure rendered in the eventual recipient's language.
         * @param message deferred error text
         * @param errorKey diagnostic key, retained independently of the text
         * @return a failure whose {@link #getErrorMessage()} is null
         * @since 7.0.0
         */
        public static ValidationResult failure(Text message, String errorKey) {
            return new ValidationResult(false, null, errorKey, Objects.requireNonNull(message, "message"));
        }

        /**
         * Returns deferred text, or null for success and legacy string failures.
         * @return deferred error text
         * @since 7.0.0
         */
        @Nullable
        public Text getErrorText() {
            return errorText;
        }

        /**
         * Creates a successful validation result.
         *
         * @return a success result
         */
        public static ValidationResult success() {
            return new ValidationResult(true, null, null);
        }

        /**
         * Creates a failed validation result with a message.
         *
         * @param errorMessage the error message
         * @return a failure result
         */
        public static ValidationResult failure(String errorMessage) {
            return new ValidationResult(false, errorMessage, null);
        }

        /**
         * Creates a failed validation result with a message and i18n key.
         *
         * @param errorMessage the error message
         * @param errorKey     the i18n key for the error
         * @return a failure result
         */
        public static ValidationResult failure(String errorMessage, String errorKey) {
            return new ValidationResult(false, errorMessage, errorKey);
        }

        /**
         * Checks if the validation was successful.
         *
         * @return true if valid
         */
        public boolean isValid() {
            return valid;
        }

        /**
         * Gets the error message if validation failed.
         *
         * @return the legacy string, or null if valid or constructed with deferred {@link Text}
         */
        @Nullable
        public String getErrorMessage() {
            return errorMessage;
        }

        /**
         * Gets the i18n key for the error message.
         *
         * @return the error key, or null if not set
         */
        @Nullable
        public String getErrorKey() {
            return errorKey;
        }
    }
}
