package com.ultikits.ultitools.command.engine;

import java.lang.reflect.Method;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.CommandKeys;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.context.MergedAnnotationResolver;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** Default help: the mappings a sender may use, chosen by the same check as usage replies and completion. */
@ApiStatus.Internal
public final class GeneratedHelp {
    private GeneratedHelp() {
        // Static rendering only.
    }

    /**
     * Sends a title and one line per usable mapping, ordered by format.
     * @param executor the executor whose mappings are listed
     * @param rootLabel the root label to print, or null to read the executor's annotation
     * @param sender the recipient
     */
    public static void send(BaseCommandExecutor executor, @Nullable String rootLabel, CommandSender sender) {
        String label = rootLabel == null ? annotatedLabel(executor) : rootLabel;
        var classTarget = CommandAccess.classTarget(executor.getClass());
        // Reflection does not promise declaration order, so the format decides.
        List<CmdMapping> usable = executor.getMappings().values().stream()
                .filter(method -> method.isAnnotationPresent(CmdMapping.class))
                .filter(method -> CommandAccess.compile(classTarget, method, mapping(method)).suggestible(sender))
                .map(GeneratedHelp::mapping).sorted(Comparator.comparing(CmdMapping::format)).toList();
        Messages messages = CommandRuntime.messages();
        messages.send(sender, Text.of(usable.isEmpty() ? CommandKeys.HELP_EMPTY : CommandKeys.HELP_TITLE,
                Arg.string("label", label)));
        for (CmdMapping mapping : usable) messages.send(sender, entry(label, mapping));
    }

    private static Text entry(String label, CmdMapping mapping) {
        Arg usage = Arg.string("usage", ("/" + label + " " + mapping.format()).trim());
        MessageKey description = description(mapping);
        return description == null ? Text.of(CommandKeys.HELP_ENTRY, usage)
                : Text.of(CommandKeys.HELP_ENTRY_DESCRIBED, usage, Arg.text("description", Text.of(description)));
    }

    /** Returns the description key, or null when it is absent or malformed. Registration warns about the latter. */
    static @Nullable MessageKey description(CmdMapping mapping) {
        if (mapping.description().isEmpty()) return null;
        try {
            return MessageKey.parse(mapping.description());
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    private static CmdMapping mapping(Method method) { return method.getAnnotation(CmdMapping.class); }

    private static String annotatedLabel(BaseCommandExecutor executor) {
        CmdExecutor annotation = MergedAnnotationResolver.find(executor.getClass(), CmdExecutor.class);
        if (annotation == null || annotation.alias().length == 0) {
            throw CommandTreeCompiler.missingLabels(executor, annotation);
        }
        return annotation.alias()[0].toLowerCase(Locale.ROOT);
    }
}
