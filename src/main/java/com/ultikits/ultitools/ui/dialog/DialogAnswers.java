package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.ui.Ack;
import com.ultikits.ultitools.ui.Choice;
import com.ultikits.ultitools.ui.ChoiceInput;
import com.ultikits.ultitools.ui.CloseReason;
import com.ultikits.ultitools.ui.Confirm;
import com.ultikits.ultitools.ui.Form;
import com.ultikits.ultitools.ui.FormInput;
import com.ultikits.ultitools.ui.FormResponse;
import com.ultikits.ultitools.ui.Notice;
import com.ultikits.ultitools.ui.SliderInput;
import com.ultikits.ultitools.ui.TextInput;
import com.ultikits.ultitools.ui.ToggleInput;
import com.ultikits.ultitools.ui.UiIntent;
import com.ultikits.ultitools.ui.UiResult;
import io.papermc.paper.dialog.DialogResponseView;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** Validates one dialog action against the original intent. */
@ApiStatus.Internal
public final class DialogAnswers {
    private final Logger logger;

    /** Creates the answer decoder with framework logging. */
    public DialogAnswers(Logger logger) {
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /** Returns a validated answer or a player-closed result. */
    public UiResult<?> read(UiIntent<?> intent, ButtonRole role, @Nullable DialogResponseView response, String owner) {
        return read(intent,role,response,owner,null);
    }

    UiResult<?> read(UiIntent<?> intent, ButtonRole role, @Nullable DialogResponseView response, String owner, @Nullable DialogModel page) {
        return read(intent, role, response, owner, page, page != null);
    }

    UiResult<?> read(UiIntent<?> intent, ButtonRole role, @Nullable DialogResponseView response, String owner,
                     @Nullable DialogModel model, boolean draft) {
        UiResult<?> result;
        try {
            result = checked(DialogMapper.unwrap(intent), role, response, model, draft);
        } catch (RuntimeException invalid) {
            return rejected(owner, reason(intent, invalid));
        }
        if (intent instanceof Confirm.Mapped<?> mapped && result instanceof UiResult.Completed<?>(Boolean yes)) {
            try {
                return new UiResult.Completed<>(mapped.answer(yes));
            } catch (Throwable failure) {
                if (failure instanceof VirtualMachineError fatal) throw fatal;
                // A mapper may capture a previous form submission.
                logger.log(Level.WARNING, "Confirm.mapAnswer failed for owner " + owner, diagnostic(failure));
                return new UiResult.Closed<>(CloseReason.INTERRUPTED);
            }
        }
        return result;
    }

    /** Retain bounded diagnostic structure without carrying user input across the logging boundary.
     * @since 7.16.0 */
    @ApiStatus.Internal
    public static Throwable diagnostic(Throwable failure) {
        return diagnostic(failure, java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()));
    }

    private static Throwable diagnostic(Throwable failure, java.util.Set<Throwable> seen) {
        // Bound both depth and fan-out. An exception may also be reachable through a cycle.
        seen.add(failure);
        // The framework byte limit has a fixed message without dialog content. Any other message may carry input.
        String type = failure.getClass().getName();
        var diagnostic = new IllegalStateException(failure instanceof DialogTextLimit ? type + ": " + failure.getMessage() : type);
        diagnostic.setStackTrace(failure.getStackTrace());
        var cause = failure.getCause();
        if (cause != null && seen.size() < 32 && !seen.contains(cause)) diagnostic.initCause(diagnostic(cause, seen));
        for (var other : failure.getSuppressed()) {
            if (seen.size() >= 32) break;
            if (!seen.contains(other)) diagnostic.addSuppressed(diagnostic(other, seen));
        }
        return diagnostic;
    }

    private static RuntimeException reason(UiIntent<?> intent, RuntimeException failure) {
        if (!(intent instanceof Form form && form.hasSensitiveInputs())) {
            if (failure instanceof IllegalArgumentException) return failure;
            throw failure;
        }
        // Reconstruct only known field diagnostics. Never retain a caller's throwable or its cause.
        if (failure.getClass() == IllegalArgumentException.class) {
            var prefixes = List.of("Missing value for ", "Invalid value for input: ", "Missing option id for ",
                    "Unknown option id for ", "Missing or incorrectly typed value for input: ");
            return form.inputs().stream().flatMap(input -> prefixes.stream().map(prefix -> prefix + input.key()))
                    .filter(message -> message.equals(failure.getMessage())).findFirst()
                    .map(IllegalArgumentException::new).orElseGet(() -> new IllegalArgumentException("Invalid form response"));
        }
        return new IllegalArgumentException("Invalid form response");
    }

    private UiResult<?> rejected(String owner, RuntimeException failure) {
        logger.log(Level.WARNING, "Rejected dialog answer for owner " + owner, failure);
        return new UiResult.Closed<>(CloseReason.PLAYER);
    }

    private static UiResult<?> checked(UiIntent<?> intent, ButtonRole role, @Nullable DialogResponseView response, @Nullable DialogModel page, boolean draft) {
        if (role instanceof ButtonRole.Cancel) {
            return new UiResult.Closed<>(CloseReason.PLAYER);
        }
        if (intent instanceof Notice && role instanceof ButtonRole.Ack) {
            return new UiResult.Completed<>(Ack.ACK);
        }
        if (intent instanceof Confirm) {
            if (role instanceof ButtonRole.Yes) {
                return new UiResult.Completed<>(true);
            }
            if (role instanceof ButtonRole.No) {
                return new UiResult.Completed<>(false);
            }
        }
        if (intent instanceof Form form && role instanceof ButtonRole.Submit) {
            if (response == null) {
                throw new IllegalArgumentException("Missing form response");
            }
            return new UiResult.Completed<>(form(form, response, page, draft, false));
        }
        if (intent instanceof Choice<?> choice && role instanceof ButtonRole.Pick pick) {
            if (pick.index() < 0 || pick.index() >= choice.options().size()) {
                throw new IllegalArgumentException("Unknown choice position");
            }
            return new UiResult.Completed<>(choice.options().get(pick.index()).value());
        }
        throw new IllegalArgumentException("Button does not belong to this intent");
    }

    Supplier<UiResult<?>> draft(Form form, @Nullable DialogResponseView response, String owner, DialogModel page) {
        try {
            if (response == null) throw new IllegalArgumentException("Missing form response");
            var values = form(form, response, page, true, true);
            return () -> new UiResult.Completed<>(values);
        } catch (RuntimeException invalid) {
            var problem = reason(form, invalid);
            return () -> rejected(owner, problem);
        }
    }

    private static FormResponse form(Form form, DialogResponseView response, @Nullable DialogModel page,
                                     boolean allowExtraLines, boolean control) {
        Map<FormInput<?>, Object> values = new IdentityHashMap<>();
        for (int index = 0; index < form.inputs().size(); index++) {
            FormInput<?> input = form.inputs().get(index);
            String wireKey = DialogModel.inputKey(index);
            Object value = switch (input) {
                case TextInput text -> control && text.sensitive() ? "" : response.getText(wireKey);
                case ToggleInput ignored -> page != null && page.inputs().get(index) instanceof DialogModel.Single ? switch (response.getText(wireKey)) {
                    case "true" -> Boolean.TRUE;
                    case "false" -> Boolean.FALSE;
                    case null, default -> throw new IllegalArgumentException("Invalid toggle");
                } : response.getBoolean(wireKey);
                case ChoiceInput<?> choice -> option(choice, response.getText(wireKey));
                case SliderInput ignored -> number(response, wireKey);
                default -> throw new IllegalArgumentException("Unsupported form input");
            };
            if (value == null) {
                throw new IllegalArgumentException("Missing value for " + input.key());
            }
            values.put(input, value);
        }
        return FormResponse.decode(form, values, allowExtraLines);
    }

    private static Object option(ChoiceInput<?> input, @Nullable String id) {
        if (id == null) {
            throw new IllegalArgumentException("Missing option id for " + input.key());
        }
        for (int index = 0; index < input.options().size(); index++) {
            if (Integer.toString(index).equals(id)) {
                return input.options().get(index).value();
            }
        }
        throw new IllegalArgumentException("Unknown option id for " + input.key());
    }

    private static double number(DialogResponseView response, String key) {
        Float value = response.getFloat(key);
        if (value == null) {
            throw new IllegalArgumentException("Missing slider value for " + key);
        }
        return value.doubleValue();
    }
}
