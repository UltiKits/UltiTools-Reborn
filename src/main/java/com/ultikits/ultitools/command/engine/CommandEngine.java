package com.ultikits.ultitools.command.engine;

import java.util.List;
import java.util.Locale;
import com.ultikits.ultitools.command.BrigadierCommand;
import java.util.Arrays;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.context.MergedAnnotationResolver;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.ApiStatus;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;

/** Internal cross-package facade; all tree and binding details stay in this package. */
@ApiStatus.Internal
public final class CommandEngine {
    private final CommandBindings bindings;
    private final NativeArgumentTypes types;
    private final LifecycleCommandInstaller installer;
    private final Logger logger;
    private boolean listenerInstalled;

    /** Creates the Paper-backed engine. */
    public CommandEngine() {
        this(new PaperNativeArgumentTypes(), Bukkit.getLogger());
    }

    CommandEngine(NativeArgumentTypes types, Logger logger) {
        this.logger = logger;
        bindings = new CommandBindings(logger, () -> Bukkit.getOnlinePlayers().forEach(player -> player.updateCommands()));
        this.types = types;
        installer = new LifecycleCommandInstaller(() -> UltiTools.getInstance().getLifecycleManager(), bindings, logger);
    }

    /**
     * Registers an annotation executor under its owner without accessing Paper's dispatcher.
     * @param owner the ownership token
     * @param ownerName the diagnostic name
     * @param executor the live executor
     * @param description the resolved description
     * @param permission the root permission
     * @param requireOp the root operator requirement
     * @param aliases the root label followed by its aliases
     * @return whether ownership accepted the command
     */
    public boolean register(Object owner, String ownerName, BaseCommandExecutor executor, String description,
            String permission, boolean requireOp, List<String> aliases) {
        installer.ensureInstalled();
        List<String> labels = aliases;
        if (labels.isEmpty()) {
            CmdExecutor annotation = MergedAnnotationResolver.find(executor.getClass(), CmdExecutor.class);
            if (annotation == null || annotation.alias().length == 0) {
                throw CommandTreeCompiler.missingLabels(executor, annotation);
            }
            labels = Arrays.asList(annotation.alias());
        }
        String label = labels.getFirst().toLowerCase(Locale.ROOT);
        var invocation = new CommandInvocation(executor, label, bindings);
        var compiler = new CommandTreeCompiler(types, CommandParsers.of(owner));
        var command = compiler.compile(executor, description, labels, permission, requireOp, invocation::run,
                invocation::help, warning -> logger.warning(() -> "Command owner '" + ownerName + "': " + warning));
        var replies = new FrameworkReplies(executor, command.tree(),
                (input, source) -> bindings.dispatch(command.label(), input, source));
        var decorated = new CompiledCommand(command.label(), command.aliases(), command.description(), replies.tree(), command.signature());
        boolean accepted = bindings.bind(owner, ownerName, executor, decorated, replies);
        if (accepted) CommandRuntime.registered(executor, label);
        return accepted;
    }

    /** Installs the framework listener once during enable, independently of command registration. */
    public synchronized void registerInternalListeners() {
        if (listenerInstalled) return;
        Bukkit.getPluginManager().registerEvents(new HiddenCommandListener(bindings), UltiTools.getInstance());
        listenerInstalled = true;
    }

    /**
     * Registers a module-provided Brigadier tree with the same ownership lifecycle.
     * @param owner the ownership token
     * @param ownerName the diagnostic name
     * @param command the hand-written command bean
     * @return whether ownership accepted the command
     */
    public boolean register(Object owner, String ownerName, BrigadierCommand command) {
        installer.ensureInstalled();
        return bindings.bind(owner, ownerName, command, HandWrittenCommands.compile(command));
    }

    /**
     * Notes a scanned executor that its author has to register, so that a forgotten one is reported.
     * @param owner the ownership token
     * @param ownerName the diagnostic name
     * @param executor the skipped executor
     */
    public void expectManualRegistration(Object owner, String ownerName, BaseCommandExecutor executor) {
        CmdExecutor annotation = MergedAnnotationResolver.find(executor.getClass(), CmdExecutor.class);
        String label = annotation == null || annotation.alias().length == 0 ? null : annotation.alias()[0].toLowerCase(Locale.ROOT);
        bindings.expectManualRegistration(owner, ownerName, executor, label);
    }

    /**
     * Releases only the specified owner's commands.
     * @param owner the ownership token
     */
    public void unregister(Object owner) { bindings.unbind(owner); }

    /**
     * Frees the labels of a module copy that is being replaced. Its commands answer until it is unregistered.
     * @param owner the copy that is being replaced
     * @return the action that gives the copy its labels back when the replacement does not start
     */
    public Runnable releaseForSupersede(Object owner) { return bindings.releaseForSupersede(owner); }

    /** Releases module, external and framework bindings together. */
    public void close() { bindings.clear(); }

    /**
     * Resolves ownership through a primary label, alias or namespaced spelling.
     * @param label the command spelling
     * @return the owner, or null when no binding exists
     */
    public Object ownerByLabel(String label) { return bindings.ownerByLabel(label); }
}
