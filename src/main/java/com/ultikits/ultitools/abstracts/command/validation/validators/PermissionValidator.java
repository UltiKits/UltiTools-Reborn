package com.ultikits.ultitools.abstracts.command.validation.validators;

import com.ultikits.ultitools.abstracts.command.CommandContext;
import com.ultikits.ultitools.abstracts.command.CommandKeys;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.abstracts.command.validation.CommandValidator;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;

import org.jetbrains.annotations.ApiStatus;

import java.lang.reflect.Method;

/**
 * Validates that the command sender has the required permission.
 * Supports both class-level and method-level permission requirements.
 * <p>
 * As of 7.0, the Brigadier tree uses {@code requires} for class-level permissions and operator
 * requirements, and on exclusive mapping paths for method-level requirements. The tree hides
 * nodes a sender cannot use; shared prefixes remain available to their public mappings. Framework
 * usage replies omit unavailable mappings, including mappings ending at a shared node.
 * <p>
 * Visibility is not a replacement for this validator. A reachable execution still checks its
 * actual sender and current permissions here, including console and panel senders, redirected
 * execution, shared nodes, and case-normalized re-dispatch. Both permission and operator checks
 * remain live rather than being captured when the command tree is registered.
 * <p>
 * In 6.x, visibility used Bukkit's {@code PluginCommand#setPermission}; that registration path
 * and {@code BaseCommandExecutor.onCommand} no longer exist.
 *
 * @author wisdomme
 * @version 2.0.0
 * @since 6.2.0
 */
public class PermissionValidator implements CommandValidator {
    
    private static final int ORDER = 200;
    
    private final String basePermission;
    private final boolean requireOp;
    
    /**
     * Creates a permission validator with no base permission requirement.
     */
    public PermissionValidator() {
        this.basePermission = null;
        this.requireOp = false;
    }
    
    /**
     * Creates a permission validator with the specified permission.
     *
     * @param permission the required permission
     * @param requireOp  whether OP is required
     */
    public PermissionValidator(String permission, boolean requireOp) {
        this.basePermission = (permission != null && !permission.isEmpty()) ? permission : null;
        this.requireOp = requireOp;
    }
    
    /** Reads the declared operator requirement for command registration without running validators. */
    @ApiStatus.Internal
    public static boolean declaresOperatorRequirement(CommandValidator validator) {
        return validator instanceof PermissionValidator permission && permission.requireOp;
    }

    @Override
    public ValidationResult validate(CommandContext context) {
        // Check OP requirement
        if (requireOp && !context.getSender().isOp()) {
            return ValidationResult.failure(
                    Text.of(CommandKeys.OP_REQUIRED),
                    "command.error.op_required"
            );
        }
        
        // Check method-level OP requirement
        Method method = context.getMatchedMethod();
        if (method != null && method.isAnnotationPresent(CmdMapping.class)) {
            CmdMapping mapping = method.getAnnotation(CmdMapping.class);
            if (mapping.requireOp() && !context.getSender().isOp()) {
                return ValidationResult.failure(
                        Text.of(CommandKeys.OP_REQUIRED),
                        "command.error.op_required"
                );
            }
        }
        
        // Check base permission
        if (basePermission != null && !context.getSender().hasPermission(basePermission)) {
            return ValidationResult.failure(
                    Text.of(CommandKeys.NO_PERMISSION, Arg.string("permission", basePermission)),
                    "command.error.no_permission"
            );
        }
        
        return validateMethodPermission(context, method);
    }

    private static ValidationResult validateMethodPermission(CommandContext context, Method method) {
        if (method != null && method.isAnnotationPresent(CmdMapping.class)) {
            CmdMapping mapping = method.getAnnotation(CmdMapping.class);
            String methodPermission = mapping.permission();
            if (!methodPermission.isEmpty() && !context.getSender().hasPermission(methodPermission)) {
                return ValidationResult.failure(
                        Text.of(CommandKeys.NO_PERMISSION, Arg.string("permission", methodPermission)),
                        "command.error.no_permission"
                );
            }
        }
        
        return ValidationResult.success();
    }
    
    @Override
    public int getOrder() {
        return ORDER;
    }
    
    @Override
    public String getName() {
        return "PermissionValidator";
    }
    
    /**
     * Creates a validator from a CmdExecutor annotation.
     *
     * @param annotation the annotation
     * @return a new validator
     */
    public static PermissionValidator fromAnnotation(CmdExecutor annotation) {
        if (annotation == null) {
            return new PermissionValidator();
        }
        return new PermissionValidator(annotation.permission(), annotation.requireOp());
    }
}
