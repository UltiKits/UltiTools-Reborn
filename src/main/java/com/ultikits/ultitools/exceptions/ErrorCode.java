package com.ultikits.ultitools.exceptions;

/**
 * Error codes for UltiTools exceptions.
 * <p>
 * Each error code belongs to a category and has a unique numeric code.
 *
 * @author wisdomme
 * @since 6.2.0
 */
public enum ErrorCode {

    // ===== General Errors (1000-1999) =====
    UNKNOWN_ERROR(1000, "Unknown error",
            "Read the exception's cause and the first failing operation, then correct that operation rather "
                    + "than handling this catch-all code as a diagnosis."),
    INVALID_ARGUMENT(1001, "Invalid argument",
            "Correct the argument or declaration named in the message to meet the operation's "
                    + "requirements."),
    NULL_POINTER(1002, "Null pointer",
            "Find the named null value, supply it before calling the operation, or handle its absence at the "
                    + "lookup boundary."),
    ILLEGAL_STATE(1003, "Illegal state",
            "Check the operation's lifecycle preconditions and move the call to a phase where the named "
                    + "resource is ready and still active."),

    // ===== Container/IoC Errors (2000-2999) =====
    BEAN_CREATION_FAILED(2000, "Bean creation failed",
            "Fix the constructor, lifecycle, scan, or proxy failure named in the cause; for AOP, use a "
                    + "supported annotation on an overridable bean and method."),
    BEAN_NOT_FOUND(2001, "Bean not found",
            "Register the requested bean in the visible container and make the lookup name or type match the "
                    + "registered definition."),
    CIRCULAR_DEPENDENCY(2002, "Circular dependency detected",
            "Break the reported bean dependency cycle by extracting the shared operation into a separate bean "
                    + "or removing one dependency edge."),
    DEPENDENCY_INJECTION_FAILED(2003, "Dependency injection failed",
            "Register the missing dependency in the module's container; for automatic registration, check the "
                    + "scan packages and put @UltiToolsModule or @EnableAutoRegister on the module main class."),
    DUPLICATE_BEAN(2004, "Duplicate bean definition",
            "Give the bean definitions distinct names or remove the duplicate registration, then update any "
                    + "named lookups."),
    MALFORMED_ANNOTATION_ALIAS(2005, "Malformed @AliasFor declaration",
            "Use an existing, type-compatible @AliasFor target and make the aliased declarations and their "
                    + "supplied values agree."),
    AMBIGUOUS_BEAN_TYPE(2006, "Ambiguous bean type resolution",
            "Request a concrete type or use a named lookup, remove the extra candidate, or give exactly one "
                    + "matching bean a higher @Service(priority = ...) value."),
    UNPROXYABLE_SINGLETON(2007, "AOP annotation on a pre-constructed registerSingleton bean",
            "Register a bean definition so the container can construct and proxy it, or remove the AOP "
                    + "annotation if the bean does not need interception."),

    // ===== Data Access Errors (3000-3999) =====
    DATA_ACCESS_ERROR(3000, "Data access error",
            "Use the cause to correct the named operation or file access; for a refused credential update, "
                    + "preserve the existing files and resolve the reported conflict before retrying."),
    ENTITY_NOT_FOUND(3001, "Entity not found",
            "Use the correct persisted identifier and store, or handle a missing record explicitly before "
                    + "updating or deleting it."),
    DATA_PERSISTENCE_FAILED(3002, "Data persistence failed",
            "Fix the reported JSON storage, journal recovery, or value serialization problem before retrying "
                    + "the flush or reopening the store."),
    DATA_QUERY_FAILED(3003, "Data query failed",
            "Use a serializable value of the mapped column type for JSON queries; for a backend query "
                    + "failure, correct the query using the underlying cause."),
    DATA_INTEGRITY_VIOLATION(3004, "Data integrity violation",
            "Stop the server, back up the affected store and journal, then restore a consistent backup or "
                    + "follow the recovery message to quarantine the named record before restarting."),
    CONNECTION_FAILED(3005, "Database connection failed",
            "Correct the configured database endpoint, credentials, or file access named in the cause, and "
                    + "make sure the backend can supply a connection."),
    TRANSACTION_FAILED(3006, "Transaction failed",
            "Use a writable transaction for writes, and fix the reported database, lock, deadline, or JSON "
                    + "journal failure before retrying the whole unit of work."),
    DATA_ENTITY_INVALID(3007, "Data entity invalid",
            "Correct the reported entity mapping, identifier, or condition; use mapped columns, valid IDs, "
                    + "and an explicit condition for deletes."),
    DATA_OPERATION_FAILED(3008, "Data operation failed",
            "Use the underlying exception to fix the entity copy, table schema, or failed store operation; "
                    + "check batch outcomes before retrying a write."),
    TRANSACTION_ROLLBACK_ONLY(3009, "Transaction was marked rollback-only by a nested scope",
            "Fix or propagate the nested failure; if the work should commit independently, put it in an "
                    + "intentional REQUIRES_NEW transaction boundary."),
    ENTITY_NOT_OWNED(3010, "Entity is not owned by the requesting plugin",
            "Use the owning module's exposed service or the EventBus for cross-module access. "
                    + "Request data operators only for entities registered to your own module or external "
                    + "plugin; an external plugin must connect through UltiToolsAPI.connect first."),

    // ===== Command Errors (4000-4999) =====
    COMMAND_ERROR(4000, "Command error",
            "Use the failing command and its cause to decide whether to correct the invocation or fix the "
                    + "named command handler."),
    COMMAND_VALIDATION_FAILED(4001, "Command validation failed",
            "Correct the input or sender state named by the validation message; change the validator only if "
                    + "its rule is wrong for that command."),
    COMMAND_PERMISSION_DENIED(4002, "Permission denied",
            "Run the command as a sender with the named permission, or ask the operator to correct the "
                    + "intended permission assignment."),
    COMMAND_COOLDOWN_ACTIVE(4003, "Command on cooldown",
            "Wait for the reported remaining seconds before retrying; if the interval is unintended, correct "
                    + "the command's cooldown declaration or binding."),
    COMMAND_PARSE_ERROR(4004, "Command parse error",
            "Supply an argument in the expected format, or fix the parameter type or parser if the command's "
                    + "declared syntax is incorrect."),
    COMMAND_EXECUTION_FAILED(4005, "Command execution failed",
            "Use the message and any underlying cause to identify what failed in the command's own "
                    + "handler, then correct the reported problem before retrying the command."),
    COMMAND_ANNOTATION_UNENFORCEABLE(4006, "Command annotation cannot be enforced by the validator chain",
            "For an @CmdMapping compilation error, use distinct literal prefixes to separate "
                    + "conflicting formats, use one parameter name and type per shared position, place "
                    + "<name...> arrays last, and register custom type parsers. For a missing validator, "
                    + "restore CooldownValidator for @CmdCD or UsageLockValidator for an active @UsageLimit "
                    + "in the effective validator chain, or remove the unsupported annotation."),
    COMMAND_SUGGEST_KEY_UNKNOWN(4007, "@CmdParam.suggest() references an unknown completer key",
            "Correct the @CmdParam suggestion key or register its completer with TabCompletionManager before "
                    + "command validation."),
    COMMAND_SUGGEST_METHOD_UNINVOCABLE(4008,
            "@CmdParam.suggest() references a method whose signature the completer cannot invoke",
            "Change the resolved suggestion method to a supported parameter signature, or point @CmdParam at "
                    + "a different callable suggestion method."),

    // ===== Configuration Errors (5000-5999) =====
    CONFIG_ERROR(5000, "Configuration error",
            "Correct the named file, converter, or binding; for config-bound @Scheduled or @CmdCD, use an "
                    + "UltiTools module and declare the required API level."),
    CONFIG_LOAD_FAILED(5001, "Configuration load failed",
            "Restore the missing resource or file access, or fix the failing configuration constructor or "
                    + "load step named in the cause before retrying."),
    CONFIG_SAVE_FAILED(5002, "Configuration save failed",
            "Restore write access and available space for the named file's directory, then retry the save "
                    + "without discarding the existing configuration."),
    CONFIG_PARSE_FAILED(5003, "Configuration parse failed",
            "Correct the YAML syntax or document structure reported for the named file, then retry the "
                    + "reload."),
    CONFIG_VALIDATION_FAILED(5004, "Configuration validation failed",
            "Correct the named value or invalid constraint declaration; if a key is written in two forms, "
                    + "keep only one representation."),

    // ===== Plugin Errors (6000-6999) =====
    PLUGIN_ERROR(6000, "Plugin error",
            "Read the module name, lifecycle operation, and underlying cause; fix the first failing "
                    + "declaration or lifecycle hook before restarting."),
    PLUGIN_LOAD_FAILED(6001, "Plugin load failed",
            "Fix the descriptor, classpath, startup cause, or registration conflict named in the error before "
                    + "attempting to load the module again."),
    PLUGIN_UNLOAD_FAILED(6002, "Plugin unload failed",
            "Fix the cleanup step named in the cause, and verify that the module releases its tasks and "
                    + "resources before trying to reload it."),
    PLUGIN_DEPENDENCY_ERROR(6003, "Plugin dependency error",
            "Install and enable a compatible version of the named dependency, or correct the module's "
                    + "dependency declaration if its name or requirement is wrong."),
    PLUGIN_CIRCULAR_DEPENDENCY(6004, "Plugin circular dependency",
            "Remove one dependency edge in the reported cycle or move the shared functionality into a third "
                    + "module that both can depend on."),

    // ===== WebSocket Errors (7000-7999) =====
    WEBSOCKET_ERROR(7000, "WebSocket error",
            "Identify the failing WebSocket stage in the cause, then correct the connection settings, message "
                    + "contract, or responder named there."),
    WEBSOCKET_CONNECTION_FAILED(7001, "WebSocket connection failed",
            "Verify endpoint reachability, TLS, and the integration's authentication state before "
                    + "reconnecting."),
    WEBSOCKET_MESSAGE_FAILED(7002, "WebSocket message failed",
            "Verify the connection is open and the message type and payload match the receiving endpoint's "
                    + "contract before sending again."),
    WEBSOCKET_RESPONDER_TYPE_OWNED_BY_FRAMEWORK(7003, "Panel responder message type is owned by the framework",
            "Choose a module-specific message type not reserved by UltiTools, and update the sender to use "
                    + "it."),
    WEBSOCKET_RESPONDER_TYPE_ALREADY_OWNED(7004, "Panel responder message type is already owned by another module",
            "Register a distinct module-specific message type and update the sender, or coordinate with the "
                    + "existing owner to use its established responder."),
    WEBSOCKET_RESPONDER_TIMEOUT(7005, "Panel responder did not complete within its timeout",
            "Make the responder's completion stage settle on every path and move or bound slow work so it can "
                    + "complete within the request deadline.");

    private final int code;
    private final String defaultMessage;
    private final String fixText;

    ErrorCode(int code, String defaultMessage, String fixText) {
        this.code = code;
        this.defaultMessage = defaultMessage;
        this.fixText = fixText;
    }

    /**
     * Gets the recommended corrective action for this error.
     *
     * @return the short repair instruction
     * @since 7.1.0
     */
    public String getFixText() {
        return fixText;
    }

    /**
     * Gets the documentation page path relative to the bundled documentation root.
     *
     * @return the path in the bundle (e.g., "errors/ULTI-3001.md")
     * @since 7.1.0
     */
    public String getDocumentationPath() {
        return "errors/" + getFormattedCode() + ".md";
    }

    /**
     * Gets the numeric error code.
     *
     * @return the error code
     */
    public int getCode() {
        return code;
    }

    /**
     * Gets the default error message.
     *
     * @return the default message
     */
    public String getDefaultMessage() {
        return defaultMessage;
    }

    /**
     * Gets the full error code string (e.g., "ULTI-3001").
     *
     * @return the formatted error code
     */
    public String getFormattedCode() {
        return "ULTI-" + code;
    }
}
