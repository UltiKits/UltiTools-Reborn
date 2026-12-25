package com.ultikits.ultitools.config;

import java.util.ArrayList;
import java.util.List;

/**
 * Collects what {@code AbstractConfigEntity#check(ConfigProblems)} finds wrong with a configuration as a whole, such as
 * a default channel that is not one of the declared channels.
 * <p>
 * The messages are logged and shown to whoever ran the reload, so name the keys and never include a secret value. The
 * framework adds the file name. The framework creates one instance per check; a test may create one the same way to call
 * its own {@code check} method directly.
 *
 * @since 7.10.0
 */
public final class ConfigProblems {
    private static final String UNSPECIFIED = "(no reason given)";

    private final List<String> refusals = new ArrayList<>();
    private final List<String> warnings = new ArrayList<>();

    /**
     * Refuses the configuration, as a violated {@code @Range} does by default: at load the module does not load (a
     * connected external plugin does not connect), a reload is refused with the running values kept, and a panel edit is
     * not applied. The file is not changed.
     *
     * @param reason what is wrong and with which keys; a {@code null} or blank reason is recorded as "(no reason given)"
     */
    public void refuse(String reason) {
        refusals.add(orUnspecified(reason));
    }

    /**
     * Accepts the configuration and logs one WARNING. On a reload the reason is also recorded in the
     * {@code ReloadReport}, whose reply lists it among the parts "not reloaded", so say which setting is not used as
     * written and what happens instead.
     *
     * @param reason what is wrong and what is used instead; a {@code null} or blank reason is recorded as
     *               "(no reason given)"
     */
    public void warn(String reason) {
        warnings.add(orUnspecified(reason));
    }

    /**
     * The reasons given to {@link #refuse(String)}, in order.
     *
     * @return an immutable snapshot; empty when nothing was refused
     */
    public List<String> getRefusals() {
        return List.copyOf(refusals);
    }

    /**
     * The reasons given to {@link #warn(String)}, in order.
     *
     * @return an immutable snapshot; empty when there was no warning
     */
    public List<String> getWarnings() {
        return List.copyOf(warnings);
    }

    private static String orUnspecified(String reason) {
        return reason == null || reason.isBlank() ? UNSPECIFIED : reason;
    }
}
