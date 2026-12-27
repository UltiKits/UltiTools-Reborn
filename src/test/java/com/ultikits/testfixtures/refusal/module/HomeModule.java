package com.ultikits.testfixtures.refusal.module;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.EnableAutoRegister;
import com.ultikits.ultitools.annotations.ExceptionCatch;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import com.ultikits.ultitools.annotations.command.CmdCD;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.exceptions.Refusal;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.ConfigText;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** A module whose service refuses, written against the public API only. */
@UltiToolsModule
@EnableAutoRegister
public class HomeModule extends UltiToolsPlugin {
    public HomeModule(Path folder) {
        super("HomeModule", "1.0.0", List.of(), List.of(), 0, HomeModule.class.getName(), folder.toString());
    }

    @Override public boolean registerSelf() { return true; }

    public Homes homes() { return getContext().getBean(Homes.class); }

    @Service
    @ExceptionCatch
    public static class Homes {
        public final List<String> names = new ArrayList<>();

        public void create(String name) {
            if ("full".equals(name)) {
                throw Refusal.of(Text.of(MessageKey.of("homes", "limit_reached"), Arg.number("max", 3)));
            }
            if ("closed".equals(name)) {
                throw Refusal.of(ConfigText.of("&7Closed: {reason}").with(
                        Arg.text("reason", Text.of(MessageKey.of("homes", "limit_reached"), Arg.number("max", 3)))));
            }
            names.add(name);
        }
    }

    @CmdExecutor(alias = "home")
    public static class HomeCommand extends BaseCommandExecutor {
        private final Homes homes;

        public HomeCommand(Homes homes) { this.homes = homes; }

        @CmdCD(60)
        @CmdMapping(format = "set <name>")
        public void set(@CmdParam("name") String name) { homes.create(name); }
    }
}
