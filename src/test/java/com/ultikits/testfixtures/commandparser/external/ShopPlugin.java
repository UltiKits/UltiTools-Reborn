package com.ultikits.testfixtures.commandparser.external;

import com.ultikits.testfixtures.commandparser.Currency;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.parser.TypeParseException;
import com.ultikits.ultitools.abstracts.command.parser.TypeParser;
import com.ultikits.ultitools.annotations.Component;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.text.Text;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

/** An ordinary plugin written against the public API only. */
public class ShopPlugin extends JavaPlugin {
    public final List<Object> received = new ArrayList<>();
    public List<String> stocked = List.of("gold", "silver");

    /** Copies the stock on creation, so each connection has a distinct service. */
    @Service
    public static class Stock {
        private final List<String> ids;

        public Stock(ShopPlugin plugin) { ids = List.copyOf(plugin.stocked); }
    }

    @Component
    public static class CurrencyParser implements TypeParser<Currency> {
        private final Stock stock;

        public CurrencyParser(Stock stock) { this.stock = stock; }

        @Override public Class<Currency> getPrimaryType() { return Currency.class; }

        @Override public List<Class<?>> getSupportedTypes() { return List.of(Currency.class); }

        @Override public Currency parse(String value) {
            if (!stock.ids.contains(value)) throw TypeParseException.localized(Text.plain("no " + value));
            return new Currency("shop", value);
        }

        @Override public Collection<String> suggestions(CommandSender sender) { return stock.ids; }
    }

    @CmdExecutor(alias = "shop")
    public static class ShopCommand extends BaseCommandExecutor {
        private final ShopPlugin plugin;

        public ShopCommand(ShopPlugin plugin) { this.plugin = plugin; }

        @CmdMapping(format = "price <currency>")
        public void price(@CmdParam("currency") Currency currency) { plugin.received.add(currency); }

        @CmdMapping(format = "unit <unit>")
        public void unit(@CmdParam("unit") TimeUnit unit) { plugin.received.add(unit); }

        @Override protected void handleHelp(CommandSender sender) { /* Not used. */ }
    }
}
