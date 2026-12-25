package com.ultikits.testfixtures.livereplacement.module;

import com.ultikits.testfixtures.livereplacement.ModuleCopy;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import com.ultikits.ultitools.interfaces.DataOperator;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

@UltiToolsModule(scanBasePackages = "com.ultikits.testfixtures.livereplacement.module")
public class StockModule extends UltiToolsPlugin implements ModuleCopy {
    private final Predicate<ModuleCopy> start;
    private final Consumer<ModuleCopy> stop;
    private DataOperator<Stock> rows;

    public StockModule(String folder, String version, Predicate<ModuleCopy> start, Consumer<ModuleCopy> stop) {
        super("LiveStock", version, List.of(), List.of(), 0, StockModule.class.getName(), folder);
        this.start = start;
        this.stop = stop;
    }

    @Override
    public boolean registerSelf() {
        rows = getDataOperator(Stock.class);
        getCommandManager().register(this, StockCommand.class);
        return start.test(this);
    }

    @Override
    protected void onUnregister() {
        stop.accept(this);
    }

    @Override
    public int amount() {
        Stock row = rows.getById("gold");
        return row == null ? -1 : row.getAmount();
    }

    @Override
    public void store(int amount) {
        if (rows.getById("gold") != null) {
            rows.update("amount", amount, "gold");
            return;
        }
        Stock row = new Stock();
        row.setId("gold");
        row.setAmount(amount);
        rows.insert(row);
    }
}
