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
final class CommandAccess {
    private CommandAccess() { /* Static visibility policy. */ }

    static boolean root(String permission, boolean requireOp, CommandSourceStack source) {
        return permission(permission, requireOp, source.getSender());
    }

    static boolean mapping(Method method, CommandSourceStack source) {
        CmdMapping mapping = method.getAnnotation(CmdMapping.class);
        return permission(mapping.permission(), mapping.requireOp(), source.getSender());
    }

    static boolean suggestible(Class<?> executor, Method method, CommandSourceStack source) {
        return mappingTarget(executor, method, source.getSender()) && mapping(method, source);
    }

    static String missingMappingPermission(Class<?> executor, Method method, CommandSourceStack source) {
        CommandSender sender = source.getSender();
        CmdMapping mapping = method.getAnnotation(CmdMapping.class);
        if (!mappingTarget(executor, method, sender) || mapping.requireOp() && !sender.isOp()
                || hasPermission(mapping.permission(), sender)) return null;
        return mapping.permission();
    }

    static boolean classVisible(Class<?> executor, CommandSourceStack source) {
        return target(classTarget(executor), source.getSender());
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

    private static boolean mappingTarget(Class<?> executor, Method method, CommandSender sender) {
        return target(CmdTargetComposition.resolve(classTarget(executor), method), sender);
    }

    private static boolean target(CmdTarget.CmdTargetType target, CommandSender sender) {
        return switch (target) {
            case BOTH -> true;
            case PLAYER -> sender instanceof Player;
            case CONSOLE -> !(sender instanceof Player);
        };
    }
}
