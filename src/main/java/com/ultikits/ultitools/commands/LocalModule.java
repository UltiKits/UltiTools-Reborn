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
import com.ultikits.ultitools.utils.PendingChanges.State;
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
                    : Text.of(MarketKeys.STATUS_INSTALLED, Arg.string("version", installed));
        }
        return switch (pending.state()) {
            case DOWNLOADING -> Text.of(MarketKeys.STATUS_DOWNLOADING);
            case PENDING -> pending.kind() == Kind.UNINSTALL ? Text.of(MarketKeys.STATUS_REMOVAL)
                    : Text.of(MarketKeys.STATUS_PENDING, Arg.string("version", String.valueOf(pending.toVersion())));
            case FAILED, NEEDS_OPERATOR, IN_PROGRESS -> Text.of(MarketKeys.STATUS_ATTENTION);
        };
    }

    /** @return {@link #status()} without the version, for a button, or {@code null} like it */
    Text brief() {
        if (pending == null) {
            return installed == null ? null : Text.of(MarketKeys.STATUS_INSTALLED_SHORT);
        }
        return pending.state() == State.PENDING && pending.kind() != Kind.UNINSTALL
                ? Text.of(MarketKeys.STATUS_PENDING_SHORT) : status();
    }

    /** Whether the version runs already or will run after the restart without another installation. */
    boolean settled(String version) {
        if (pending == null) {
            return version.equals(installed);
        }
        return pending.kind() != Kind.UNINSTALL && version.equals(pending.toVersion())
                && pending.state() != State.FAILED && pending.state() != State.NEEDS_OPERATOR;
    }

    Tone tone() {
        return pending == null ? Tone.SUCCESS : Tone.WARNING;
    }
}
