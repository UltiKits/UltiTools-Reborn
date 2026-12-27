package com.ultikits.ultitools.manager;

import java.util.List;
import me.clip.placeholderapi.PlaceholderAPIPlugin;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** One prefix of a {@link HostPlaceholders} as PlaceholderAPI sees it. Loaded only while that plugin is enabled. */
@ApiStatus.Internal
final class PlaceholderApiExpansion extends PlaceholderExpansion {
    private final HostPlaceholders host;
    private final String prefix;

    private PlaceholderApiExpansion(HostPlaceholders host, String prefix) {
        this.host = host;
        this.prefix = prefix;
    }

    /** Registers the prefix unless it is taken: PlaceholderAPI itself would drop the expansion that has it. */
    static void register(HostPlaceholders host, String prefix, RegistrationLedger ledger) {
        PlaceholderExpansion owner = PlaceholderAPIPlugin.getInstance().getLocalExpansionManager().getExpansion(prefix);
        if (owner != null) {
            HostPlaceholders.warn(host.hostName() + " cannot provide %" + prefix + "_…%: the prefix \"" + prefix
                    + "\" already belongs to the expansion \"" + owner.getName() + "\" " + owner.getVersion() + " by "
                    + owner.getAuthor() + ", which keeps working. Fix: remove that expansion and restart, or ask the "
                    + "author of " + host.hostName() + " to set @Placeholder(prefix = …).", null);
            return;
        }
        PlaceholderApiExpansion expansion = new PlaceholderApiExpansion(host, prefix);
        ledger.push(expansion::withdraw);
        if (!expansion.register()) {
            host.warnNotRegistered(prefix, null);
        }
    }

    /**
     * PlaceholderAPI unregisters by prefix alone, so check that it still has this object. Its own
     * {@code isRegistered()} only compares the prefix, author and version.
     */
    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    private void withdraw() {
        PlaceholderAPIPlugin placeholderApi = PlaceholderAPIPlugin.getInstance();
        if (placeholderApi != null && placeholderApi.getLocalExpansionManager().getExpansion(prefix) == this) {
            unregister();
        }
    }

    @Override public String getIdentifier() { return prefix; }
    @Override public String getAuthor() { return host.hostName(); }
    @Override public String getVersion() { return host.hostVersion(); }
    @Override public List<String> getPlaceholders() { return host.placeholders(prefix); }

    /** Survives {@code /papi reload}. */
    @Override public boolean persist() { return true; }

    @Override
    public @Nullable String onRequest(@Nullable OfflinePlayer player, String requested) {
        return host.answer(prefix, player, requested,
                word -> word ? PlaceholderAPIPlugin.booleanTrue() : PlaceholderAPIPlugin.booleanFalse());
    }
}
