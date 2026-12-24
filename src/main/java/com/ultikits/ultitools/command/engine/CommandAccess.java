package com.ultikits.ultitools.command.engine;

import java.lang.reflect.Method;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import com.ultikits.ultitools.abstracts.command.validation.CmdTargetComposition;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdTarget;
import com.ultikits.ultitools.context.MergedAnnotationResolver;
import io.papermc.paper.command.brigadier.CommandSourceStack;

/** Side-effect-free visibility checks; execution still runs the executor's validator chain. */
record CommandAccess(Method method, CmdTarget.CmdTargetType senderType, String permission, boolean requireOp) {
    static CommandAccess compile(CmdTarget.CmdTargetType classTarget, Method method, CmdMapping mapping) {
        return new CommandAccess(method, CmdTargetComposition.resolve(classTarget, method),
                mapping.permission(), mapping.requireOp());
    }

    static boolean root(String permission, boolean requireOp, CommandSourceStack source) {
        return permission(permission, requireOp, source.getSender());
    }

    boolean suggestible(CommandSourceStack source) { return suggestible(source.getSender()); }

    boolean suggestible(CommandSender sender) {
        return target(senderType, sender) && permission(permission, requireOp, sender);
    }

    String missingMappingPermission(CommandSourceStack source) {
        CommandSender sender = source.getSender();
        if (!target(senderType, sender) || requireOp && !sender.isOp() || hasPermission(permission, sender)) return null;
        return permission;
    }

    static CmdTarget.CmdTargetType classTarget(Class<?> executor) {
        CmdTarget annotation = MergedAnnotationResolver.find(executor, CmdTarget.class);
        return annotation == null ? CmdTarget.CmdTargetType.BOTH : annotation.value();
    }

    private static boolean permission(String permission, boolean requireOp, CommandSender sender) {
        return (!requireOp || sender.isOp()) && hasPermission(permission, sender);
    }

    private static boolean hasPermission(String permission, CommandSender sender) {
        return permission == null || permission.isEmpty() || sender.hasPermission(permission);
    }

    static boolean target(CmdTarget.CmdTargetType target, CommandSender sender) {
        return switch (target) {
            case BOTH -> true;
            case PLAYER -> sender instanceof Player;
            case CONSOLE -> !(sender instanceof Player);
        };
    }
}
