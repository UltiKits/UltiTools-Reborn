package com.ultikits.ultitools.utils;

import java.math.BigInteger;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.regex.Pattern;

import org.bukkit.permissions.Permissible;
import org.bukkit.permissions.PermissionAttachmentInfo;

/**
 * Reads a number that a server owner grants as the last part of a permission, such as {@code home.max.5}.
 *
 * @since 7.10.0
 */
public final class PermissionLimits {
    private static final Pattern DIGITS = Pattern.compile("[0-9]+");
    private static final BigInteger LARGEST = BigInteger.valueOf(Integer.MAX_VALUE);

    private PermissionLimits() {
    }

    /**
     * Returns the highest {@code n} for which {@code who} has the permission {@code node.n}.
     * <pre>{@code
     * int homes = PermissionLimits.highest(player, "home.max").orElse(config.getDefaultHomes());
     * }</pre>
     * Only granted numbers that {@link Permissible#getEffectivePermissions()} lists count. A denied number is skipped
     * and does not cap a lower or higher one. Operator status alone names no number and neither does
     * {@code home.max.*}, so check a separate permission for "no limit". A number above {@link Integer#MAX_VALUE}
     * counts as that value.
     *
     * <p>Let server owners grant the number itself, to a player or a group, and do not declare numbered permissions in
     * {@code plugin.yml}. The server's own permission system also lists children of a granted permission and declared
     * permissions whose default applies: a declared {@code home.max.1} counts for every operator unless its
     * {@code default} says otherwise. A permission plugin may list neither; LuckPerms does not, although
     * {@code hasPermission} answers true for them.
     *
     * <p>Call it on the server thread.
     *
     * @param who  the player or other permission holder
     * @param node the permission before the number, without the final dot; case does not matter
     * @return the highest granted number, or empty if none is granted
     * @throws IllegalArgumentException if {@code node} is blank or ends with a dot
     */
    public static OptionalInt highest(Permissible who, String node) {
        if (node.isBlank() || node.endsWith(".")) {
            throw new IllegalArgumentException("Expected the permission before the number, without the final dot: '" + node + "'");
        }
        String prefix = node.toLowerCase(Locale.ROOT) + '.';
        return who.getEffectivePermissions().stream()
                .filter(PermissionAttachmentInfo::getValue)
                .map(info -> info.getPermission().toLowerCase(Locale.ROOT))
                .filter(permission -> permission.startsWith(prefix))
                .map(permission -> permission.substring(prefix.length()))
                .filter(DIGITS.asMatchPredicate())
                .mapToInt(digits -> new BigInteger(digits).min(LARGEST).intValue())
                .max();
    }
}
