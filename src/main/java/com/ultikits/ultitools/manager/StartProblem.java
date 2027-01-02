package com.ultikits.ultitools.manager;

import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.text.Text;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * Why a module or an external plugin did not start, as text that is safe to keep: no class, exception or plugin
 * object that would hold a refused JAR in memory. Not a record, so a field can be added later.
 *
 * @since 7.13.0
 */
@ApiStatus.Internal
@Getter
@AllArgsConstructor(access = AccessLevel.PACKAGE)
public final class StartProblem {
    /** What the server owner can do about it. */
    public enum Kind {
        /** The JAR is damaged or is not a module. */
        FILE,
        /** The module and the running framework do not fit together. */
        VERSION,
        /** The module was compiled for a newer Java than the server runs on. */
        JAVA,
        /** It uses a class or member that this server version does not have. */
        SERVER,
        /** Another module or plugin is missing or did not start. */
        DEPENDENCY,
        /** One of the modules that wait for each other in a loop. */
        CYCLE,
        /** Only ordered after modules that depend on each other in a loop, without being one of them. */
        AFTER_CYCLE,
        /** A configuration file holds a value the module refuses. */
        CONFIG,
        /** This module is already running from another copy. */
        DUPLICATE,
        /** Everything else, most often a defect of the module or plugin itself. */
        ERROR;

        static Kind of(ErrorCode code) {
            return switch (code) {
                case MODULE_JAR_INVALID, MODULE_DESCRIPTOR_MAIN_MISSING, MODULE_MAIN_TYPE_INVALID,
                        MODULE_MAIN_CLASS_FOREIGN, MODULE_MAIN_CLASS_UNLOADABLE, MODULE_JAR_CLASSPATH_FAILED -> FILE;
                case MODULE_API_LEVEL_INVALID, MODULE_API_LEVEL_TOO_LOW, MODULE_API_LEVEL_TOO_HIGH,
                        MODULE_API_LINKAGE_MISMATCH -> VERSION;
                case PLUGIN_DEPENDENCY_ERROR, MODULE_DEPENDENCY_CLASS_UNAVAILABLE -> DEPENDENCY;
                case PLUGIN_CIRCULAR_DEPENDENCY -> CYCLE;
                case CONFIG_LOAD_FAILED, CONFIG_SAVE_FAILED, CONFIG_PARSE_FAILED, CONFIG_VALIDATION_FAILED -> CONFIG;
                case MODULE_DUPLICATE_COPY -> DUPLICATE;
                default -> ERROR;
            };
        }
    }

    /** Whether this is an external plugin that failed to connect, not a module. */
    private final boolean external;
    /** The declared name, or the JAR's file name when it declares none. */
    private final String name;
    private final @Nullable String version;
    /** The JAR's file name without its folder; {@code null} for an external plugin or an unknown source. */
    private final @Nullable String file;
    private final Kind kind;
    /** One line in the words of the start-up log, with its error code. */
    private final String reason;
    /** What to do, for a kind whose advice names versions; {@code null} for the others. */
    private final @Nullable Text advice;
}
