package com.ultikits.testfixtures.livereplacement.ledgernext;

import com.ultikits.testfixtures.livereplacement.LedgerCopy;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import com.ultikits.ultitools.interfaces.DataOperator;
import java.util.List;

/** The next version of the ledger module: it stores {@code trades} under another name and {@code note} as a number. */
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
        Account row = new Account();
        row.setId(id);
        row.setTrades(trades);
        if (accounts.getById(id) == null) {
            accounts.insert(row);
        } else {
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
    public void addTradeInTransaction(String id, Runnable work) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void saveInTransaction(String id, int trades, Runnable beforeCommit) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void saveNote(String id, String note) {
        throw new UnsupportedOperationException();
    }

    @Override
    public Integer archived(String id) {
        Archive row = getDataOperator(Archive.class).getById(id);
        return row == null ? null : row.getAmount();
    }

    @Override
    public void archive(String id, int amount) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void takeSeat(String id, String place) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void swapSeats(String first, String second) {
        throw new UnsupportedOperationException();
    }

    @Override
    public String seat(String id) {
        throw new UnsupportedOperationException();
    }

    @Override
    public Integer tradesInOtherView(String id) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void renameInTransaction(String from, String to) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void changeEntity(String id, int trades, String tag, boolean update) {
        throw new UnsupportedOperationException();
    }

    @Override
    public List<String> tags(String id) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int archiveIfAbsent(String id, int amount) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void saveAndArchiveInTransaction(String id, int trades, int amount) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void moveSeat(String id, String place) {
        throw new UnsupportedOperationException();
    }
}
