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
        add(module, Permission.loadPermissions(nodes, invalid, PermissionDefault.OP));
    }

    private void add(String module, List<Permission> nodes) {
        var server = Bukkit.getPluginManager();
        Map<String, Permission> accepted = new LinkedHashMap<>();
        List<String> taken = new ArrayList<>();
        for (Permission node : nodes) {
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
                    "If the nodes belong to this module, remove the other definition from permissions.yml, "
                            + "the other plugin or the other module, then restart.");
        }
    }

    /**
     * Unregisters the nodes this module registered and withdraws what they granted.
     *
     * @param module the module name, for log messages
     * @return an action that registers the same nodes again
     */
    @SuppressWarnings("PMD.CompareObjectsWithEquals") // Only the exact node registered here belongs to the module.
    Runnable release(String module) {
        List<Permission> held = registered;
        registered = List.of();
        if (held.isEmpty()) {
            return () -> { /* Nothing to restore. */ };
        }
        var server = Bukkit.getPluginManager();
        Set<Permissible> holders = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Permission node : held) {
            if (server.getPermission(node.getName()) != node) {
                continue;
            }
            // Unsubscribed holders are recalculated once, below, instead of once per node.
            for (Permissible holder : node.getPermissibles()) {
                holders.add(holder);
                server.unsubscribeFromPermission(node.getName(), holder);
            }
            // removePermission() alone leaves the node among the server's default grants.
            PermissionDefault original = node.getDefault();
            node.setDefault(PermissionDefault.FALSE);
            server.removePermission(node);
            node.setDefault(original);
        }
        holders.forEach(Permissible::recalculatePermissions);
        return () -> add(module, held);
    }

    private static void warn(String message, String fix) {
        Bukkit.getLogger().log(Level.WARNING, new Diagnostic(ErrorCode.PLUGIN_ERROR, message).renderWithFix(fix));
    }
}
