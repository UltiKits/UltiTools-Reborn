package com.ultikits.testfixtures.commandparser.module;

import com.ultikits.testfixtures.commandparser.Currency;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.parser.TypeParser;
import com.ultikits.ultitools.annotations.Component;
import com.ultikits.ultitools.annotations.EnableAutoRegister;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.command.CommandSender;

/** A module with its own parser for the type the shop plugin also parses. */
@UltiToolsModule
@EnableAutoRegister
public class BankModule extends UltiToolsPlugin {
    public final List<Object> received = new ArrayList<>();

    public BankModule(Path folder) {
        super("BankModule", "1.0.0", List.of(), List.of(), 0, BankModule.class.getName(), folder.toString());
    }

    @Override public boolean registerSelf() { return true; }

    @Component
    public static class CurrencyParser implements TypeParser<Currency> {
        @Override public Class<Currency> getPrimaryType() { return Currency.class; }
        @Override public List<Class<?>> getSupportedTypes() { return List.of(Currency.class); }
        @Override public Currency parse(String value) { return new Currency("bank", value); }
    }

    @CmdExecutor(alias = "bank")
    public static class BankCommand extends BaseCommandExecutor {
        private final UltiToolsPlugin module;

        public BankCommand(UltiToolsPlugin module) { this.module = module; }

        @CmdMapping(format = "open <currencies...>")
        public void open(@CmdParam("currencies") Currency[] currencies) {
            ((BankModule) module).received.addAll(List.of(currencies));
        }

        @Override protected void handleHelp(CommandSender sender) { /* Not used. */ }
    }
}
