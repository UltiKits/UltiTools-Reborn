package com.ultikits.ultitools.commands;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.entities.PluginEntity;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.utils.ModuleListings;
import com.ultikits.ultitools.utils.PendingChanges.Kind;
import com.ultikits.ultitools.utils.PendingChanges.PendingChange;
import com.ultikits.ultitools.utils.PluginInstallUtils;

/** What this server has of one catalogue module: the running version and the change waiting for a restart. */
record LocalModule(String installed, PendingChange pending) {

    /** Reads the pending record from disk, so call it off the server thread. */
    static LocalModule of(ModuleListings.Module module) {
        var entry = new PluginEntity();
        entry.setIdentifyString(module.identifier());
        entry.setName(module.name());
        String installed = UltiTools.getInstance().getPluginManager().getPluginList().stream()
                .filter(loaded -> PluginInstallCommands.isSameModule(loaded, entry))
                .map(UltiToolsPlugin::getVersion).findFirst().orElse(null);
        return new LocalModule(installed, PluginInstallUtils.pendingChanges().findByModule(module.identifier()));
    }

    /** @return the state in a few words, or {@code null} for a module this server does not have */
    Text status() {
        if (pending == null) {
            return installed == null ? null
                    : AdminPages.text("market.status.installed", Arg.string("version", installed));
        }
        return switch (pending.state()) {
            case DOWNLOADING -> AdminPages.text("market.status.downloading");
            case PENDING -> pending.kind() == Kind.UNINSTALL ? AdminPages.text("market.status.removal")
                    : AdminPages.text("market.status.pending", Arg.string("version", String.valueOf(pending.toVersion())));
            case FAILED, NEEDS_OPERATOR, IN_PROGRESS -> AdminPages.text("market.status.attention");
        };
    }

    Tone tone() {
        return pending == null ? Tone.SUCCESS : Tone.WARNING;
    }
}
