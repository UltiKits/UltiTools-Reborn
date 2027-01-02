package com.ultikits.ultitools.commands;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.entities.PluginEntity;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.utils.ModuleListings;
import com.ultikits.ultitools.utils.ModuleNames;
import com.ultikits.ultitools.utils.PendingChanges.Kind;
import com.ultikits.ultitools.utils.PendingChanges.PendingChange;
import com.ultikits.ultitools.utils.PendingChanges.State;
import com.ultikits.ultitools.utils.PluginInstallUtils;
import com.ultikits.ultitools.utils.VersionComparatorUtil;
import java.io.File;
import java.util.List;

/**
 * What this server has of one catalogue module.
 *
 * @param installed the running version, or {@code null}
 * @param argument  what names the running module in {@code /upm uninstall}, or {@code null} if that cannot remove it
 * @param pending   the change waiting for a restart, or {@code null}
 * @param name      the name that the module itself declares, or {@code null} if it is not known
 * @param inPlugins the name of its file in {@code plugins/}, which {@code /upm} does not change, or {@code null} if it does
 *                  not run from there
 */
record LocalModule(String installed, String argument, PendingChange pending, String name, String inPlugins) {
    LocalModule(String installed, String argument, PendingChange pending) { this(installed, argument, pending, null, null); }

    /** Reads the pending record from disk, so call it off the server thread. */
    static LocalModule of(ModuleListings.Module module) {
        var entry = new PluginEntity();
        entry.setIdentifyString(module.identifier());
        entry.setName(module.name());
        var manager = UltiTools.getInstance().getPluginManager();
        var modules = manager.getPluginList();
        var running = modules.stream()
                .filter(loaded -> PluginInstallCommands.isSameModule(loaded, entry)).findFirst();
        var inPlugins = running.map(manager::pluginsFolderJar);
        var pending = PluginInstallUtils.pendingChanges().findByModule(module.identifier());
        return new LocalModule(running.map(UltiToolsPlugin::getVersion).orElse(null),
                inPlugins.isPresent() ? null : running.map(loaded -> argument(loaded, modules)).orElse(null), pending,
                running.map(UltiToolsPlugin::getPluginName).orElse(pending == null ? null : pending.module()),
                inPlugins.map(File::getName).orElse(null));
    }

    /** The identifier, or the runtime name if there is no identifier or another module is named like it. */
    private static String argument(UltiToolsPlugin loaded, List<UltiToolsPlugin> modules) {
        String identifier = ModuleNames.normalize(loaded.getIdentifyString());
        return identifier != null && ModuleNames.find(identifier, modules).equals(List.of(loaded)) ? identifier : loaded.getPluginName();
    }

    /** Whether the module runs and no change of it waits for the restart. */
    boolean removable() {
        return argument != null && (pending == null || pending.state() == State.FAILED);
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

    /** @return {@link #status()} in a word or two, for a button that also has the name on it, or {@code null} like it */
    Text brief() {
        if (pending == null) {
            return installed == null ? null : Text.of(MarketKeys.STATUS_INSTALLED_SHORT);
        }
        return switch (pending.state()) {
            case DOWNLOADING -> status();
            case PENDING -> Text.of(MarketKeys.STATUS_PENDING_SHORT);
            case FAILED, NEEDS_OPERATOR, IN_PROGRESS -> Text.of(MarketKeys.STATUS_ATTENTION_SHORT);
        };
    }

    /** Whether installing the version replaces an older one that runs. */
    boolean updatedBy(String version) {
        return installed != null && VersionComparatorUtil.compare(installed, version) < 0;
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
