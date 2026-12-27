package com.ultikits.ultitools.abstracts.command.validation;

import com.ultikits.ultitools.abstracts.command.CommandContext;
import com.ultikits.ultitools.text.Text;
import javax.annotation.Nullable;

import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

import lombok.SneakyThrows;
import org.jetbrains.annotations.ApiStatus;

/**
 * Manages a chain of validators that are executed in order.
 * Thread-safe implementation supporting dynamic validator registration.
 *
 * @author wisdomme
 * @version 2.0.0
 * @since 6.2.0
 */
public final class ValidatorChain {

    private final List<CommandValidator> validators = new CopyOnWriteArrayList<>();
    private volatile boolean sorted = true;

    /**
     * Creates an empty validator chain.
     */
    public ValidatorChain() {
    }

    /**
     * Creates a validator chain with the specified validators.
     *
     * @param validators the validators to add
     */
    public ValidatorChain(Collection<CommandValidator> validators) {
        this.validators.addAll(validators);
        sort();
    }

    /**
     * Adds a validator to the chain.
     *
     * @param validator the validator to add
     * @return this chain for fluent chaining
     */
    public ValidatorChain addValidator(CommandValidator validator) {
        Objects.requireNonNull(validator, "Validator cannot be null");
        validators.add(validator);
        sorted = false;
        return this;
    }

    /**
     * Removes a validator from the chain.
     *
     * @param validator the validator to remove
     * @return this chain for fluent chaining
     */
    public ValidatorChain removeValidator(CommandValidator validator) {
        validators.remove(validator);
        return this;
    }

    /**
     * Removes all validators of the specified type.
     *
     * @param validatorClass the validator class to remove
     * @return this chain for fluent chaining
     */
    public ValidatorChain removeValidators(Class<? extends CommandValidator> validatorClass) {
        validators.removeIf(v -> validatorClass.isInstance(v));
        return this;
    }

    /**
     * Clears all validators from the chain.
     *
     * @return this chain for fluent chaining
     */
    public ValidatorChain clear() {
        validators.clear();
        return this;
    }

    /**
     * The single applicability check every caller must use before asking a validator to {@link
     * CommandValidator#validate}. {@link #validate} and {@link #validateAll} both call this
     * (rather than {@code validator.shouldValidate(context)} directly) so there is exactly one
     * place this decision lives; a caller OUTSIDE this class that needs the same decision --
     * {@code BaseCommandExecutor}'s gated help path, which invokes select validators directly
     * without running the full chain -- calls this too, instead of re-declaring the same one-line
     * condition a second time (WR-02, #413).
     *
     * This method is framework-internal and is not a supported extension point.
     *
     * @param validator the validator to check
     * @param context   the command context
     * @return {@code true} iff {@code validator} should be asked to validate this context
     * @since 6.3.0
     */
    @ApiStatus.Internal
    public static boolean isApplicable(CommandValidator validator, CommandContext context) {
        return validator.shouldValidate(context);
    }

    /**
     * Validates the context through all validators in the chain.
     * Stops at the first failure.
     *
     * <p>An exception or error thrown from a validator's {@link CommandValidator#shouldValidate} or
     * {@link CommandValidator#validate} refuses the dispatch: every validator that already passed
     * receives {@link CommandValidator#onRefused} once, in chain order, and then the original
     * failure propagates unchanged, with any failure a refusal hook threw attached to it as
     * suppressed. The throwing validator itself, and every validator after it, receives nothing
     * (#568 for {@code validate}; case 49 for {@code shouldValidate}).
     *
     * @param context the command context to validate
     * @return the result of the validation
     */
    public ChainValidationResult validate(CommandContext context) {
        return validateAfter(context, null);
    }

    /**
     * Continues an admitted invocation without acquiring its locks a second time.
     * @param context the resolved invocation
     * @param prior successful checks already performed before resolution, or null
     * @return the combined chain result
     */
    @ApiStatus.Internal
    public ChainValidationResult validateAfter(CommandContext context, @Nullable ChainValidationResult prior) {
        ensureSorted();

        List<CommandValidator.ValidationResult> results = new ArrayList<>();
        List<CommandValidator> passedValidators = new ArrayList<>();
        if (prior != null) {
            results.addAll(prior.getAllResults());
            passedValidators.addAll(prior.getPassedValidators());
        }

        for (CommandValidator validator : validators) {
            CommandValidator.ValidationResult result;
            try {
                if (!isApplicable(validator, context)) {
                    continue;
                }
                result = validator.validate(context);
            } catch (Throwable e) {
                // #568: a validator that throws refuses the dispatch as surely as one that returns a
                // failure, so the validators that already passed -- a UsageLockValidator that took
                // its lock -- must hear of it before the exception leaves the chain. The applicability
                // check sits inside the same boundary: an exception from shouldValidate leaks the
                // lock just the same (case 49).
                notifyRefused(context, passedValidators, e);
                throw e;
            }
            results.add(result);

            if (!result.isValid()) {
                return ChainValidationResult.failure(context, validator, result, results, passedValidators);
            }

            passedValidators.add(validator);
        }

        return ChainValidationResult.success(context, results, passedValidators);
    }

    /**
     * Calls {@link CommandValidator#onRefused(CommandContext)} on each of {@code passedValidators},
     * in order, for a dispatch refused after they passed: before the mapped method ran (#568), or by the
     * method itself with a {@link com.ultikits.ultitools.exceptions.Refusal}.
     * Every hook runs even when an earlier one throws, so one validator's failing hook cannot keep a
     * later validator -- a {@code UsageLockValidator} -- from releasing what it holds; the first
     * failure a hook threw is rethrown afterwards, with any later ones suppressed on it.
     *
     * @param context          the command context
     * @param passedValidators the validators that passed for this dispatch, in chain order; may be
     *                         {@code null}
     * @since 6.3.0
     */
    @ApiStatus.Internal
    public static void notifyRefused(CommandContext context, List<CommandValidator> passedValidators) {
        notifyRefused(context, passedValidators, null);
    }

    /**
     * Runs every refusal hook, suppressing hook failures on {@code pending} if a failure is already
     * propagating. With no pending failure, rethrows the first hook failure after running all hooks.
     */
    @ApiStatus.Internal
    @SneakyThrows // a hook can throw a checked exception it does not declare
    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    public static void notifyRefused(CommandContext context, List<CommandValidator> passedValidators,
                                     Throwable pending) {
        if (passedValidators == null) {
            return;
        }
        Throwable first = pending;
        for (CommandValidator passed : passedValidators) {
            try {
                passed.onRefused(context);
            } catch (Throwable e) {
                if (first == null) {
                    first = e;
                } else if (first != e) {
                    first.addSuppressed(e);
                }
            }
        }
        if (pending == null && first != null) {
            throw first;
        }
    }

    /**
     * Validates the context through all validators, collecting all failures.
     * Does not stop at the first failure.
     *
     * <p>A returned result, valid or not, calls no refusal hook: the caller owns refusal for it.
     * An exception or error thrown from a validator's {@link CommandValidator#shouldValidate} or
     * {@link CommandValidator#validate} is handled as in {@link #validate}: every validator that
     * already passed receives {@link CommandValidator#onRefused} once, in chain order, and then the
     * original failure propagates unchanged, with any failure a refusal hook threw attached to
     * it as suppressed (case 49).
     *
     * @param context the command context to validate
     * @return the result containing all validation results
     */
    public ChainValidationResult validateAll(CommandContext context) {
        ensureSorted();

        List<CommandValidator.ValidationResult> results = new ArrayList<>();
        List<CommandValidator> failedValidators = new ArrayList<>();
        List<CommandValidator> passedValidators = new ArrayList<>();

        for (CommandValidator validator : validators) {
            CommandValidator.ValidationResult result;
            try {
                if (!isApplicable(validator, context)) {
                    continue;
                }
                result = validator.validate(context);
            } catch (Throwable e) {
                // Same boundary as validate(): a validator that took something (a lock) must hear
                // of the refusal before the exception leaves the chain (case 49).
                notifyRefused(context, passedValidators, e);
                throw e;
            }
            results.add(result);

            if (!result.isValid()) {
                failedValidators.add(validator);
            } else {
                passedValidators.add(validator);
            }
        }

        if (failedValidators.isEmpty()) {
            return ChainValidationResult.success(context, results, passedValidators);
        } else {
            return ChainValidationResult.multipleFailures(context, failedValidators, results, passedValidators);
        }
    }

    /**
     * Gets the number of validators in the chain.
     *
     * @return the number of validators
     */
    public int size() {
        return validators.size();
    }

    /**
     * Checks if the chain is empty.
     *
     * @return true if empty
     */
    public boolean isEmpty() {
        return validators.isEmpty();
    }

    /**
     * Gets an unmodifiable view of the validators.
     *
     * @return unmodifiable list of validators
     */
    public List<CommandValidator> getValidators() {
        ensureSorted();
        return Collections.unmodifiableList(validators);
    }

    private void ensureSorted() {
        if (!sorted) {
            sort();
        }
    }

    private void sort() {
        validators.sort(Comparator.comparingInt(CommandValidator::getOrder));
        sorted = true;
    }

    /**
     * Result of chain validation.
     */
    public static final class ChainValidationResult {
        private final boolean valid;
        private final CommandValidator failedValidator;
        private final List<CommandValidator> allFailedValidators;
        private final CommandValidator.ValidationResult failedResult;
        private final List<CommandValidator.ValidationResult> allResults;
        private final List<CommandValidator> passedValidators;
        private final Object callIdentity;

        private ChainValidationResult(CommandContext context,
                                      boolean valid,
                                      CommandValidator failedValidator,
                                      List<CommandValidator> allFailedValidators,
                                      CommandValidator.ValidationResult failedResult,
                                      List<CommandValidator.ValidationResult> allResults,
                                      List<CommandValidator> passedValidators) {
            this.callIdentity = context == null ? null : context.callIdentity();
            this.valid = valid;
            this.failedValidator = failedValidator;
            this.allFailedValidators = allFailedValidators != null ?
                    Collections.unmodifiableList(allFailedValidators) : Collections.emptyList();
            this.failedResult = failedResult;
            this.allResults = Collections.unmodifiableList(allResults);
            this.passedValidators = passedValidators != null
                    ? Collections.unmodifiableList(new ArrayList<>(passedValidators))
                    : Collections.emptyList();
        }

        static ChainValidationResult success(CommandContext context,
                                              List<CommandValidator.ValidationResult> allResults,
                                              List<CommandValidator> passedValidators) {
            return new ChainValidationResult(context, true, null, null, null, allResults, passedValidators);
        }

        static ChainValidationResult failure(CommandContext context,
                                             CommandValidator failedValidator,
                                             CommandValidator.ValidationResult failedResult,
                                             List<CommandValidator.ValidationResult> allResults,
                                             List<CommandValidator> passedValidators) {
            return new ChainValidationResult(context, false, failedValidator,
                    Collections.singletonList(failedValidator), failedResult, allResults, passedValidators);
        }

        static ChainValidationResult multipleFailures(CommandContext context,
                                                      List<CommandValidator> failedValidators,
                                                      List<CommandValidator.ValidationResult> allResults,
                                                      List<CommandValidator> passedValidators) {
            return new ChainValidationResult(context, false,
                    failedValidators.isEmpty() ? null : failedValidators.get(0),
                    failedValidators,
                    null,
                    allResults,
                    passedValidators);
        }

        /**
         * Checks if all validations passed.
         *
         * @return true if valid
         */
        public boolean isValid() {
            return valid;
        }

        /**
         * Gets the first failed validator.
         *
         * @return the failed validator, or null if valid
         */
        public CommandValidator getFailedValidator() {
            return failedValidator;
        }

        /**
         * Gets all failed validators.
         *
         * @return list of failed validators
         */
        public List<CommandValidator> getAllFailedValidators() {
            return allFailedValidators;
        }

        /**
         * Gets the first failed result.
         *
         * @return the failed result, or null if valid
         */
        public CommandValidator.ValidationResult getFailedResult() {
            return failedResult;
        }

        /**
         * Gets all validation results.
         *
         * @return list of all results
         */
        public List<CommandValidator.ValidationResult> getAllResults() {
            return allResults;
        }

        /**
         * Gets the ordered list of validators whose {@link CommandValidator#validate(CommandContext)}
         * succeeded during this chain run. This is the single source of truth {@code executeCommand}
         * drives {@link CommandValidator#onComplete(CommandContext, boolean)} from -- a validator
         * absent from this list receives no post-action call, whether because it was skipped, never
         * reached, or failed.
         *
         * @return unmodifiable, ordered list of validators that passed during this chain run
         * @since 6.3.0
         */
        public List<CommandValidator> getPassedValidators() {
            return passedValidators;
        }

        /**
         * Identifies the command call that was validated, as {@link CommandContext#callIdentity()}. What a
         * validator acquired for that call is given back under this identity, whichever context the
         * call is executed with.
         *
         * @return the identity of the validated call, or null if the chain was run without a context
         * @since 7.10.1
         */
        @Nullable
        @ApiStatus.Internal
        public Object callIdentity() {
            return callIdentity;
        }

        /**
         * Returns deferred text from the first failure, or null for success or a legacy string failure.
         * @return the first failure's deferred text
         * @since 7.0.0
         */
        @Nullable
        public Text getErrorText() {
            if (failedResult != null) {
                return failedResult.getErrorText();
            }
            for (CommandValidator.ValidationResult result : allResults) {
                if (!result.isValid()) {
                    return result.getErrorText();
                }
            }
            return null;
        }

        /**
         * Gets the error message from the first failure.
         *
         * @return the legacy string, or null if valid or the first failure carries deferred text
         */
        @Nullable
        public String getErrorMessage() {
            if (failedResult != null) {
                return failedResult.getErrorMessage();
            }
            for (CommandValidator.ValidationResult result : allResults) {
                if (!result.isValid()) {
                    return result.getErrorMessage();
                }
            }
            return null;
        }
    }

    /**
     * Builder for creating validator chains.
     */
    public static final class Builder {
        private final List<CommandValidator> validators = new ArrayList<>();

        /**
         * Adds a validator to the chain.
         *
         * @param validator the validator to add
         * @return this builder
         */
        public Builder add(CommandValidator validator) {
            validators.add(Objects.requireNonNull(validator));
            return this;
        }

        /**
         * Adds all validators to the chain.
         *
         * @param validators the validators to add
         * @return this builder
         */
        public Builder addAll(Collection<CommandValidator> validators) {
            this.validators.addAll(validators);
            return this;
        }

        /**
         * Builds the validator chain.
         *
         * @return the built chain
         */
        public ValidatorChain build() {
            return new ValidatorChain(validators);
        }
    }

    /**
     * Creates a new builder for validator chains.
     *
     * @return a new builder
     */
    public static Builder builder() {
        return new Builder();
    }
}
