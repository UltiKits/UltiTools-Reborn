package com.ultikits.testfixtures.refusal.external;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.ExceptionCatch;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.annotations.command.CmdCD;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.command.BrigadierCommand;
import com.ultikits.ultitools.exceptions.Refusal;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.ConfigText;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.plugin.java.JavaPlugin;

/** An ordinary plugin whose service refuses, written against the public API only. */
public class WarpPlugin extends JavaPlugin {
    public final List<String> names = new ArrayList<>();

    @Service
    @ExceptionCatch
    public static class Warps {
        private final WarpPlugin plugin;

        public Warps(WarpPlugin plugin) { this.plugin = plugin; }

        public void create(String name) {
            if ("full".equals(name)) {
                throw Refusal.of(Text.of(MessageKey.of("homes", "limit_reached"), Arg.number("max", 3)));
            }
            if ("closed".equals(name)) {
                throw Refusal.of(ConfigText.of("&7Closed: {reason}").with(
                        Arg.text("reason", Text.of(MessageKey.of("homes", "limit_reached"), Arg.number("max", 3)))));
            }
            plugin.names.add(name);
        }
    }

    @CmdExecutor(alias = "warp")
    public static class WarpCommand extends BaseCommandExecutor {
        private final Warps warps;

        public WarpCommand(Warps warps) { this.warps = warps; }

        @CmdCD(60)
        @CmdMapping(format = "set <name>")
        public void set(@CmdParam("name") String name) { warps.create(name); }
    }

    @Service
    public static class RawWarpCommand implements BrigadierCommand {
        private final Warps warps;

        public RawWarpCommand(Warps warps) { this.warps = warps; }

        @Override
        public LiteralCommandNode<CommandSourceStack> node() {
            return LiteralArgumentBuilder.<CommandSourceStack>literal("rawwarp").executes(context -> {
                warps.create("full");
                return Command.SINGLE_SUCCESS;
            }).build();
        }
    }
}
