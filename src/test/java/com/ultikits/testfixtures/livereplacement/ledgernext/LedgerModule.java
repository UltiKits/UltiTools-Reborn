package com.ultikits.testfixtures.livereplacement.ledgernext;

import com.ultikits.testfixtures.livereplacement.LedgerCopy;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import com.ultikits.ultitools.interfaces.DataOperator;
import java.util.List;

/** A later version of the ledger module: it stores {@code trades} under another name and {@code note} as a number. */
@UltiToolsModule(scanBasePackages = "com.ultikits.testfixtures.livereplacement.ledgernext")
public class LedgerModule extends UltiToolsPlugin implements LedgerCopy {
    private final Script script;
    private DataOperator<Account> accounts;

    public LedgerModule(String folder, String version, Script script) {
        super("Ledger", version, List.of(), List.of(), 0,
                "com.ultikits.testfixtures.livereplacement.ledger.LedgerModule", folder);
        this.script = script;
    }

    @Override
    public boolean registerSelf() {
        accounts = getDataOperator(Account.class);
        return script.start().test(this);
    }

    @Override
    public Integer trades(String id) {
        Account row = accounts.getById(id);
        return row == null ? null : row.getTrades();
    }

    @Override
    public void save(String id, int trades) {
        Account row = accounts.getById(id);
        if (row == null) {
            row = new Account();
            row.setId(id);
            row.setTrades(trades);
            accounts.insert(row);
        } else {
            row.setTrades(trades);
            accounts.updateCounted(row);
        }
    }

    @Override
    public void delete(String id) {
        accounts.delById(id);
    }

    @Override
    public List<String> unreadable() {
        return List.copyOf(accounts.unreadableIds());
    }

    @Override
    public Integer archived(String id) {
        Archive row = getDataOperator(Archive.class).getById(id);
        return row == null ? null : row.getAmount();
    }
}
