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
            "If a static initializer failed, fix the initializer. Otherwise, fix the constructor, lifecycle, "
                    + "scan, or proxy failure named in the message; for AOP, use a supported annotation on an "
                    + "overridable bean and method."),
    BEAN_NOT_FOUND(2001, "Bean not found",
            "Register the requested bean in the visible container and make the lookup name or type match the "
                    + "registered definition."),
    CIRCULAR_DEPENDENCY(2002, "Circular dependency detected",
            "Break the reported bean dependency cycle by extracting the shared operation into a separate bean "
                    + "or removing one dependency edge."),
    DEPENDENCY_INJECTION_FAILED(2003, "Dependency injection failed",
            "Register the missing dependency in the host's container. For scanned components, use "
                    + "@Service/@Component and include the class in the scan. For @ConfigEntity in a module, put "
                    + "@UltiToolsModule or @EnableAutoRegister on the module main class with config enabled (the default) "
                    + "and check the scan roots. Use @UltiToolsModule.scanBasePackages for explicit roots. "
                    + "Use getAllConfigs() for manual "
                    + "registration only when config auto-registration is disabled. For an external plugin, put "
                    + "the @ConfigEntity class in the plugin's own JAR under its main class's package and "
                    + "call UltiToolsAPI.connect(this). "
                    + "Let the container assemble the owning object, and use @Autowired(required = false) only for optional fields."),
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
            "Stop the server and back up the affected data. For repeated @Unique values, delete or change the "
                    + "listed rows. For a damaged journal record, restore a consistent backup or follow the "
                    + "recovery message to quarantine the named record. Then restart the server."),
    CONNECTION_FAILED(3005, "Database connection failed",
            "Correct the configured database endpoint, credentials, or file access named in the message, and "
                    + "make sure the backend can supply a connection."),
    TRANSACTION_FAILED(3006, "Transaction failed",
            "Use a writable transaction for writes, and fix the reported database, lock, deadline, or JSON "
                    + "journal failure. If a SQLite or MySQL commit fails (CommitOutcomeUnknownException), the outcome "
                    + "is unknown. The database may have applied the commit. To avoid duplicate writes, re-read "
                    + "the affected data or switch to a conditional write before retrying. If a retry is safe and still needed, "
                    + "retry the whole unit of work in a new transaction."),
    DATA_ENTITY_INVALID(3007, "Data entity invalid",
            "Correct the reported entity mapping, identifier, or condition; use mapped columns, valid IDs, "
                    + "and an explicit condition for deletes."),
    DATA_OPERATION_FAILED(3008, "Data operation failed",
            "Use the underlying exception to fix the entity copy, table schema, or failed store operation; "
                    + "check batch outcomes before retrying a write. After a lost connection, the write may be stored, "
                    + "so re-read the data first."),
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
            "Restore CooldownValidator for @CmdCD or UsageLockValidator for an active @UsageLimit "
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
            "Correct the named file, converter, or binding. For config-bound @Scheduled, @CmdCD or "
                    + "@EnabledBy, register the configuration entity with the owning module or connected external "
                    + "plugin. Modules must also declare the required API level."),
    CONFIG_LOAD_FAILED(5001, "Configuration load failed",
            "Restore the missing resource or file access, or fix the load step named in the message before retrying."),
    CONFIG_SAVE_FAILED(5002, "Configuration save failed",
            "Restore write access and available space for the named file's directory, then retry the save "
                    + "without discarding the existing configuration."),
    CONFIG_PARSE_FAILED(5003, "Configuration parse failed",
            "Correct the YAML syntax or document structure reported for the named file, then retry the "
                    + "reload."),
    CONFIG_VALIDATION_FAILED(5004, "Configuration validation failed",
            "Correct the named value or invalid constraint declaration; if a key is written in two forms, "
                    + "keep only one representation. If construction failed and the class declares a (String) constructor, "
                    + "fix its accessibility or the exception it throws. If the class has no (String) constructor, provide an accessible "
                    + "no-arg constructor that sets the path."),

    // ===== Plugin Errors (6000-6999) =====
    PLUGIN_ERROR(6000, "Plugin error",
            "Read the module name, lifecycle operation, and underlying cause; fix the first failing "
                    + "declaration or lifecycle hook before restarting."),
    PLUGIN_LOAD_FAILED(6001, "Plugin load failed",
            "Fix the descriptor, classpath, startup cause, or registration conflict named in the error before "
                    + "attempting to load the module again."),
    PLUGIN_UNLOAD_FAILED(6002, "Plugin unload failed",
            "Fix the cleanup step named in the message, and verify that the module releases its tasks and "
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
                    + "complete within the request deadline."),

    // Added in 7.1; appended so existing enum ordinals do not change.

    // IoC and bean assembly (2xxx)
    BEAN_NAME_UNDETERMINED(2008, "Bean name could not be determined",
            "Register a named concrete class instead of passing an anonymous class."),
    BEAN_POST_CONSTRUCT_FAILED(2009, "Bean initialization callback failed",
            "Use a no-argument @PostConstruct method and fix the underlying exception in the named "
                    + "callback."),
    BEAN_FACTORY_METHOD_FAILED(2010, "Bean factory method failed",
            "Use a no-argument @Bean method that returns a non-null instance, and fix the exception "
                    + "in that factory method or its returned bean."),
    BEAN_CONFIGURATION_CREATION_FAILED(2011, "Bean configuration class could not be assembled",
            "Give the @Configuration class an accessible no-argument constructor, and fix the cause shown "
                    + "for that class."),
    BEAN_AUTOWIRE_FIELD_INACCESSIBLE(2012, "Autowired field could not be assigned",
            "Declare the named @Autowired field as a writable instance field on the managed class "
                    + "instead of relying on reflective writes to a non-writable field."),

    // Command declaration (4xxx)
    COMMAND_EXECUTOR_ANNOTATION_MISSING(4009, "Command executor declaration is missing",
            "Pass a non-null command executor whose class declares @CmdExecutor with at least one "
                    + "usable label."),
    COMMAND_LABELS_MISSING(4010, "Command has no usable labels",
            "Declare at least one root label or alias in the command declaration."),
    COMMAND_MAPPING_DUPLICATE_PATH(4011, "Multiple command mappings claim one executable path",
            "Give the conflicting @CmdMapping methods distinct executable paths, including when a "
                    + "trailing greedy parameter receives no input."),
    COMMAND_PARAMETER_BINDING_MISMATCH(4012, "Command format and method parameters disagree",
            "Match every format placeholder to a method parameter with the same @CmdParam name, and "
                    + "remove parameter bindings absent from the format."),
    COMMAND_GREEDY_POSITION_INVALID(4013, "Greedy command parameter is not last",
            "Move the greedy placeholder to the end of the @CmdMapping format, or use a "
                    + "non-greedy argument before later nodes."),
    COMMAND_GREEDY_TYPE_INVALID(4014, "Greedy command parameter has an unsupported type",
            "Bind the greedy placeholder to String or an array with a supported element type, or "
                    + "remove the ellipsis for a single value."),
    COMMAND_ARGUMENT_TYPE_UNMAPPED(4015, "Command parameter has no argument mapping",
            "Use a supported command parameter type, or add a TypeParser component for the custom type "
                    + "to the module or plugin that declares the command."),
    COMMAND_MAPPING_NODE_CONFLICT(4016, "Command mappings define conflicting sibling nodes",
            "Use distinct literal prefixes or one consistent parameter name and type for competing "
                    + "parameters. If a placeholder and a sibling literal share a name, rename one of them."),
    COMMAND_LABEL_ALREADY_OWNED(4017, "Command label is already owned",
            "Rename the conflicting command label or alias to a name that no other UltiTools command uses. "
                    + "If two of your own classes share a root, move their @CmdMapping methods into one class."),
    COMMAND_TARGET_COMPOSITION_INVALID(4018, "Command sender declarations conflict",
            "Remove the conflicting method-level @CmdTarget, or make the executor's sender scope "
                    + "broad enough for every mapping and narrow individual methods as needed."),

    // Configuration binding (5xxx)
    CONFIG_CONVERTER_DUPLICATE(5005, "More than one config converter is registered for a type",
            "Keep only one class annotated with @ConfigConverterFor for the named type in the host's scan "
                    + "packages."),
    CONFIG_CONVERTER_DECLARATION_INVALID(5006, "Discovered config converter could not be constructed",
            "Make the annotated class implement ConfigConverter and supply a public no-argument "
                    + "constructor that succeeds."),
    CONFIG_CONVERTER_MISSING(5007, "No converter covers a declared config field type",
            "Register a converter for the missing type with @ConfigConverterFor in the host's "
                    + "scan packages, or use a supported plain-data field type such as Map<String, Object>."),
    CONFIG_DEFAULT_CONVERSION_FAILED(5008, "Declared config default cannot be converted",
            "Correct the named field's declared default and make its converter read the same "
                    + "plain-data shape that it writes."),
    CONFIG_VALUE_SERIALIZATION_FAILED(5009, "Configuration field could not be converted to plain data",
            "Correct the named field value or its converter so toPlain produces YAML-compatible "
                    + "data for that field type."),
    CONFIG_MERGED_VALUE_CONVERSION_FAILED(5010, "Merged configuration value could not be bound",
            "Make the field's converter accept the combinations that a merge of valid values can produce, "
                    + "or save or discard the host's in-memory changes before reloading the file."),
    CONFIG_UPDATE_VALUES_REFUSED(5011, "Proposed values could not be bound to configuration fields",
            "Correct the reported keys and values to match the entity's declared paths and types, "
                    + "then retry the edit."),
    CONFIG_EDIT_REQUIRES_RELOAD(5012, "Configuration cannot be edited until it loads successfully",
            "Make sure the named file is readable, valid and writable, reload it successfully, and only then "
                    + "retry the edit or save."),
    CONFIG_ENTITY_NOT_INITIALIZED(5013, "Configuration entity is not initialized",
            "Obtain the registered configuration entity from the owning module or connected plugin after initialization "
                    + "instead of calling save or reload on an uninitialized instance."),
    CONFIG_OPERATION_WRONG_THREAD(5014, "Configuration operation requires the server thread",
            "Move the configuration operation to the server thread; keep unrelated background work "
                    + "off that thread."),
    CONFIG_ENTRY_UNDECLARED(5015, "Configuration entry is not declared",
            "Use the exact @ConfigEntry path, or the field name if there is no explicit path, on "
                    + "the registered entity."),
    CONFIG_MAP_ENTRY_INVALID(5016, "Configuration map edit has an invalid target or key",
            "Target a declared Map configuration entry and pass the intended presence and a "
                    + "non-null, representable map key."),
    CONFIG_WRITE_ENTRIES_MISSING(5017, "Configuration write names no entries",
            "Pass at least one declared @ConfigEntry path when requesting an explicit entry write."),
    CONFIG_ENTITY_PATH_UNREGISTERED(5018, "No configuration entity matches the requested path",
            "Use the registered module-relative @ConfigEntity path and ensure its entity is "
                    + "registered before requesting an update or save."),
    CONFIG_ENTITY_TYPE_MISMATCH(5019, "Registered configuration entity has a different type",
            "Pass the configuration entity class registered for the requested path, or correct the "
                    + "path to match the requested class."),
    CONFIG_ENTITY_PATH_AMBIGUOUS(5020, "Configuration path matches several modules",
            "Instead of a path-only update, use the owning module's getConfig(path, type) to obtain the "
                    + "entity and call updateProperties(jsonObject) on it."),

    // Module loading (6xxx)
    MODULE_JAR_INVALID(6005, "Module JAR failed validation",
            "Replace the rejected file with a readable, valid .jar no larger than 100 MB (104,857,600 "
                    + "bytes) and containing no more than 10,000 entries, then restart."),
    MODULE_DESCRIPTOR_MAIN_MISSING(6006, "Module descriptor has no readable main declaration",
            "Package a readable plugin.yml at the JAR root with main set to the fully qualified "
                    + "name of the module's own entry class."),
    MODULE_API_LEVEL_INVALID(6007, "Module descriptor has no valid API level",
            "Set api-version in the packaged module plugin.yml to the integer UltiTools API level "
                    + "the module targets, then rebuild the JAR."),
    MODULE_API_LEVEL_TOO_LOW(6008, "Module API level is below the loading minimum",
            "Install a compatible module build or migrate and rebuild the module against a "
                    + "supported API; changing only api-version does not repair binary compatibility."),
    MODULE_MAIN_TYPE_INVALID(6009, "Module main class is not a concrete UltiToolsPlugin",
            "Point main in the module plugin.yml to a concrete subclass of UltiToolsPlugin packaged "
                    + "in that module's JAR."),
    MODULE_MAIN_CLASS_FOREIGN(6010, "Module main class resolves from another JAR",
            "Package the module's own uniquely named entry class and point main to it; remove any "
                    + "conflicting obsolete JAR before restarting."),
    MODULE_API_LINKAGE_MISMATCH(6011, "Module main class does not link to the running UltiTools API",
            "Install or rebuild a module compatible with the running UltiTools API, or upgrade "
                    + "UltiTools-API if the module was built for a newer version. Changing only api-version does not "
                    + "repair binary compatibility."),
    MODULE_MAIN_CLASS_UNLOADABLE(6012, "Declared module main class could not be loaded",
            "Check that main matches the class packaged in the JAR and make every required runtime "
                    + "dependency available; use the reported cause to identify the missing or incompatible "
                    + "class."),
    MODULE_BOOTSTRAP_FAILED(6013, "Module bootstrap failed",
            "Correct the bootstrapper declaration or failing code and restart with a compatible JAR. "
                    + "After a module update, check the enable log for rollback before changing any JARs."),
    MODULE_BOOTSTRAPPER_TYPE_INVALID(6014, "Declared bootstrapper does not implement ModuleBootstrap",
            "Point bootstrapper to a concrete module class that implements ModuleBootstrap, or omit "
                    + "the entry if the module has no early bootstrap hook."),
    MODULE_BOOTSTRAPPER_CLASS_FOREIGN(6015, "Bootstrapper class is not from its declaring module JAR",
            "Package the bootstrapper in its own module JAR under a unique class name and set "
                    + "bootstrapper to that class in plugin.yml."),
    MODULE_JAR_ENTITY_SCAN_FAILED(6016, "Module or connected plugin archive could not be scanned for entities",
            "Check the named JAR and the first scan cause, then replace an unreadable archive or "
                    + "supply the dependency required by the entity classes."),
    MODULE_CLASSES_SKIPPED(6017, "Classes were skipped during startup scanning",
            "Correct the named classes' packaging or names, supply missing runtime dependencies, "
                    + "rebuild against the running API, or update UltiTools-API if the JAR was built for a "
                    + "newer version; then restart to scan the corrected JAR."),
    MODULE_LEGACY_LOAD_ORDER_ACTIVE(6018, "Legacy module order bypasses dependency resolution",
            "Remove -Dultitools.useLegacyPluginLoading=true from the server launch options and "
                    + "correct any dependency errors reported on the next start."),
    MODULE_DEPENDENCY_CLASS_UNAVAILABLE(6019, "Class is not available to modules",
            "Make the required class available at runtime; if a server plugin provides it, install "
                    + "the plugin and declare it in the module plugin.yml under depend or softdepend as "
                    + "appropriate, rebuild the module against the running UltiTools-API, or update "
                    + "UltiTools-API if the module was built for a newer version."),

    // Additional WARNING-level diagnostics reserved after the initial inventory.
    BEAN_CONTEXT_ENTRY_CREATION_FAILED(2013, "Module context entry could not be registered",
            "Point @ContextEntry at a concrete class with an accessible no-argument constructor and correct "
                    + "any failure in its construction or bean initialization."),
    BEAN_PACKAGE_SCAN_FAILED(2014, "Component package could not be scanned",
            "Check the named scan package and cause, and replace an unreadable JAR with a correctly "
                    + "packaged copy before restarting."),
    COMMAND_LABEL_OCCUPIED_IN_PAPER(4019, "Paper did not register an occupied command label",
            "Choose a command label or alias that is not occupied on the server, then restart to register "
                    + "it."),
    COMMAND_REGISTRATION_DEFERRED(4020, "Command registration deferred until the next Paper command lifecycle",
            "Register the command during module startup or, for an external plugin, call "
                    + "UltiToolsAPI.connect(this) during onEnable(), before Paper builds its initial command tree. "
                    + "To activate a late binding, run /minecraft:reload or restart the server."),
    COMMAND_PROCESSING_MESSAGE_KEY_INVALID(4021, "Command processing message key is invalid",
            "Set processingMessageKey to a valid namespace:path message key, or leave it empty to use the framework default."),
    CONFIG_MODULE_CHANGE_CONFLICT(5021, "Configuration change conflicts with the file",
            "Reload the named file, reconcile the reported keys with the operator changes, and retry only "
                    + "the intended in-memory edits."),
    CONFIG_NULL_ELEMENTS_OMITTED(5022, "Null configuration elements were omitted",
            "Remove or replace the null elements before saving the named field; do not rely on null "
                    + "elements being preserved."),
    CONFIG_COMMENT_KEY_MISSING(5023, "Configuration comment translation is missing",
            "Add the named comment key to the host's message catalogue or correct the key in the "
                    + "@ConfigEntry comment."),
    CONFIG_STORED_VALUE_CONVERSION_FAILED(5024, "Stored configuration value was not bound",
            "Correct the stored value for the reported key, or fix the field converter if it rejects a "
                    + "supported value, then reload the file."),
    CONFIG_UNSAVED_CHANGES_DROPPED(5025, "Unsaved configuration changes were dropped",
            "To persist these changes, save them explicitly on the server thread "
                    + "while the configuration entity is still registered."),
    MODULE_API_LEVEL_TOO_HIGH(6020, "Module requires a newer UltiTools API level",
            "Upgrade UltiTools-API or install a module build targeting the running API. If the declaration "
                    + "is wrong, correct it to match the API actually used and rebuild."),
    MODULE_DUPLICATE_COPY(6021, "Another copy of the module takes precedence",
            "Stop the server, keep only the intended compatible module JAR, and restart."),
    MODULE_DEPENDENCY_NAME_AMBIGUOUS(6022, "Several modules match a dependency name",
            "Give modules distinct plugin.yml names and refer to the intended module by that name rather "
                    + "than by its ambiguous main class simple name."),
    MODULE_JAR_CLASSPATH_FAILED(6023, "Module JAR could not be added to the classpath",
            "Check the named JAR and its read access, replace it if needed, and restart."),
    COMMAND_REGISTRATION_FAILED(4022, "Command registration failed",
            "Fix the command tree that the named executor declares, using the cause below; "
                    + "every command of this owner has been unregistered.");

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
