package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.permissions.Permissible;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * The permission nodes one module declares in its {@code plugin.yml}, registered with the server while
 * the module is loaded. The server reads this section only for its own plugins.
 */
@ApiStatus.Internal
final class ModulePermissions {
    private List<Permission> registered = List.of();

    /**
     * Registers the declared nodes by the server's own {@code plugin.yml} rules. A node without
     * {@code default} is granted to operators only.
     *
     * @param module   the module name, for log messages
     * @param declared the value of the descriptor's {@code permissions} key, or null when absent
     */
    void register(String module, @Nullable Object declared) {
        if (declared == null) {
            return;
        }
        if (!(declared instanceof Map<?, ?> nodes)) {
            warn("Module '" + module + "' declares 'permissions' in plugin.yml as something other than a mapping "
                    + "of permission nodes. None of its nodes were registered.",
                    "Write each node as a key under 'permissions:', then rebuild the module JAR and restart.");
            return;
        }
        String invalid = "[UltiTools-API] Permission node '%s' in plugin.yml of module '"
                + module.replace("%", "%%") + "' is invalid";
        var server = Bukkit.getPluginManager();
        Map<String, Permission> accepted = new LinkedHashMap<>();
        List<String> taken = new ArrayList<>();
        for (Permission node : Permission.loadPermissions(nodes, invalid, PermissionDefault.OP)) {
            String key = node.getName().toLowerCase(Locale.ENGLISH);
            if (server.getPermission(key) != null || accepted.putIfAbsent(key, node) != null) {
                taken.add(node.getName());
            }
        }
        if (!accepted.isEmpty()) {
            registered = List.copyOf(accepted.values());
            server.addPermissions(registered);
        }
        if (!taken.isEmpty()) {
            warn("Module '" + module + "' declares permission nodes that are already registered: "
                    + String.join(", ", taken) + ". The existing definitions stay in effect.",
                    "Definitions in the server's permissions.yml are intended overrides and need no action. If the "
                            + "module's own code registers a node too, its author should keep the code or the "
                            + "plugin.yml entry; if another plugin or module uses the same name, one author should "
                            + "rename the node.");
        }
    }

    /** Unregisters the nodes this module registered and withdraws what they granted. */
    @SuppressWarnings("PMD.CompareObjectsWithEquals") // Only the exact node registered here belongs to the module.
    void unregister() {
        if (registered.isEmpty()) {
            return;
        }
        var server = Bukkit.getPluginManager();
        Set<Permissible> holders = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Permission node : registered) {
            // A module may have removed its node in code. The server clears defaults only under a registered name.
            Permission current = server.getPermission(node.getName());
            if (current == null) {
                server.addPermission(node);
            }
            // Unsubscribed holders are recalculated once, below, instead of once per node.
            for (Permissible holder : node.getPermissibles()) {
                holders.add(holder);
                server.unsubscribeFromPermission(node.getName(), holder);
            }
            // removePermission() alone leaves the node among the server's default grants.
            node.setDefault(PermissionDefault.FALSE);
            if (current == null || current == node) {
                server.removePermission(node);
            }
        }
        registered = List.of();
        holders.forEach(Permissible::recalculatePermissions);
    }

    private static void warn(String message, String fix) {
        Bukkit.getLogger().log(Level.WARNING, new Diagnostic(ErrorCode.PLUGIN_ERROR, message).renderWithFix(fix));
    }
}
